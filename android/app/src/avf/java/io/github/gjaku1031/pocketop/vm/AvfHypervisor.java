package io.github.gjaku1031.pocketop.vm;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.SharedMemory;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;

import io.github.gjaku1031.pocketop.relay.FdLink;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * 안드로이드의 AVF 로 가상 머신을 켠다. 쓰는 API 는 모두 숨은 것이라 이름으로 부른다: AOSP {@code packages/modules/Virtualization} 의
 * {@code android.system.virtualmachine} (안드로이드 16, 17).
 * <p>
 * 공개된 설정에는 공유 창과 코어 수를 말할 자리가 없다. 그래서 가상 머신을 만드는 Binder 부름({@code IVirtualizationService.createVm})
 * 앞에 끼어들어 그 순간의 원래 설정에 채운다. 안드로이드 16 은 가상 머신 객체를 만들 때, 17 은 켤 때 서비스를 잡고, 그 서비스는 약하게만
 * 붙잡혀 있다: 우리가 {@link #service} 로 쥐고 있어야 끼어든 것이 그대로 쓰인다.
 */
@SuppressLint({"PrivateApi", "BlockedPrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi"})   // 공개 API 로는 우리 커널을 켤 길이 없다
final class AvfHypervisor implements Hypervisor {
    private static final String TAG = "PocketopVm";
    private static final String VM = "android.system.virtualmachine.", RAW = "android.system.virtualizationservice.";
    private static final String NAME = "pocketop-";
    /** {@code VirtualMachineManager.CAPABILITY_NON_PROTECTED_VM} */
    private static final int NON_PROTECTED = 2;
    /** {@code VirtualMachineManager.FEATURE_NETWORK} 의 값 */
    private static final String NETWORK = "com.android.kvm.NETWORK";
    /** {@code CPU_TOPOLOGY_ONE_CPU}. 진짜 수는 원래 설정에 채운다 */
    private static final int ONE_CPU = 0;
    /** {@code DEBUG_LEVEL_FULL}: 이것이라야 콘솔을 받는다 */
    private static final int DEBUG_FULL = 1;
    /** {@code VirtualMachineCallback.STOP_REASON_KILLED} */
    private static final int KILLED = 1;
    /** {@code VirtualMachine.STATUS_RUNNING} */
    private static final int RUNNING = 1;
    /** 콘솔의 파이프는 쓰는 쪽이 이 프로세스에도 열려 있어 끝이 오지 않는다. 이만큼 조용하면 멈췄는지 본다 (ms) */
    private static final int CONSOLE_POLL_MS = 500;

    private final Context app;
    private boolean open;
    /** {@link #hook} 이 끼어든 {@code VirtualizationService} */
    private Object service;
    /** 다음 {@code createVm} 에 채울 것. 채우면 null 이 된다 */
    private RawEdit edit;
    /** 채워서 만든 가상 머신의 Binder ({@code IVirtualMachine}) */
    private Object made;

    AvfHypervisor(Context app) { this.app = app; }

    /** 이 안드로이드에 쓸 것이 없거나 막혀 있다 */
    static final class Absent extends IOException {
        /** 없는 것의 이름. 안드로이드의 이름이라 화면에 그대로 보인다 */
        final String name;

        Absent(String name, Throwable cause) {
            super(name, cause);
            this.name = name;
        }
    }

    /** 원래 설정({@code VirtualMachineRawConfig})을 고치는 일 */
    private interface RawEdit {
        void apply(Object raw) throws ReflectiveOperationException;
    }

    // ================= 이름으로 부르기 =================

    private static Object call(Object target, Class<?> in, String name, Class<?>[] types, Object... args) throws IOException {
        try {
            Method m = in.getDeclaredMethod(name, types);
            m.setAccessible(true);
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw new IOException(name + ": " + e.getCause(), e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IOException(name, e);
        }
    }

    private static Object call(Object target, String name) throws IOException { return call(target, target.getClass(), name, new Class<?>[0]); }

    private static Object call(Object target, String name, Class<?> type, Object arg) throws IOException {
        return call(target, target.getClass(), name, new Class<?>[] {type}, arg);
    }

    private static Class<?> type(String name) throws IOException {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IOException(name, e);
        }
    }

    private static Object make(String name) throws ReflectiveOperationException { return Class.forName(name).getDeclaredConstructor().newInstance(); }

    private static void put(Object o, String field, Object value) throws ReflectiveOperationException {
        Field f = o.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, value);
    }

    private static Object take(Object o, String field) throws ReflectiveOperationException {
        Field f = o.getClass().getDeclaredField(field);
        f.setAccessible(true);
        return f.get(o);
    }

    // ================= 준비 =================

    private synchronized Object manager() throws IOException {
        if (!open) {
            try {
                open = HiddenApiBypass.addHiddenApiExemptions("Landroid/system/virtualmachine/", "Landroid/system/virtualizationservice/");
            } catch (LinkageError | AssertionError e) {
                throw new Absent(VM + "*", e);   // 안드로이드의 속이 달라지면 예외가 아니라 이것을 던진다
            }
            if (!open) throw new Absent(VM + "*", null);
        }
        Object m = app.getSystemService(type(VM + "VirtualMachineManager"));
        if (m == null) throw new Absent("VirtualMachineManager", null);
        return m;
    }

    /** 없으면 켜거나 끌 수 없는 것들: 클래스, 그 안에서 쓰는 이름들. 안드로이드가 바뀌면 여기서 먼저 걸린다 */
    private static final String[][] NEEDED = {
        {VM + "VirtualMachineManager", "getCapabilities", "create"},
        {VM + "VirtualizationService", "getInstance", "mBinder"},
        {VM + "VirtualMachineCustomImageConfig$Builder", "setName", "setKernelPath", "setInitrdPath", "addParam", "addDisk", "build"},
        {VM + "VirtualMachineCustomImageConfig$Disk", "RWDisk"},
        {VM + "VirtualMachineConfig$Builder", "setProtectedVm", "setMemoryBytes", "setCpuTopology", "setDebugLevel", "setVmOutputCaptured",
            "setCustomImageConfig", "build"},
        {VM + "VirtualMachine", "setCallback", "run", "getConsoleOutput", "connectVsock"},
        {VM + "VirtualMachineCallback", "onStopped"},
        {RAW + "IVirtualizationService", "createVm"},
        {RAW + "IVirtualMachine", "stop"},
        {RAW + "VirtualMachineConfig", "getRawConfig"},
        {RAW + "VirtualMachineRawConfig", "kernel", "initrd", "disks", "customMemoryBackingFiles", "cpuOptions"},
        {RAW + "DiskImage", "image"},
        {RAW + "CustomMemoryBackingFile", "file", "rangeStart", "size"},
        {RAW + "CpuOptions", "cpuTopology"},
        {RAW + "CpuOptions$CpuTopology", "cpuCount"},
    };

    /** 없어도 켜지는 것들: 네트워크, 앞 폴더 치우기, 끊지 못했을 때 정말 도는지 묻기 */
    private static final String[][] WANTED = {
        {VM + "VirtualMachineManager", "isFeatureEnabled", "delete"},
        {VM + "VirtualMachineCustomImageConfig$Builder", "useNetwork"},
        {VM + "VirtualMachine", "stop", "getStatus"},
        {RAW + "IVirtualMachine", "getState"},
        {RAW + "VirtualMachineState", "NOT_STARTED", "DEAD"},
    };

    /**
     * 없는 것을 찾는다. 이름만 본다.
     *
     * @param used 클래스와 그 안에서 쓰는 이름들
     * @return 없는 것들의 이름. 클래스가 없으면 그 이름 하나로
     */
    static List<String> absent(String[][] used) {
        List<String> gone = new ArrayList<>();
        for (String[] u : used) {
            String shortName = u[0].substring(u[0].lastIndexOf('.') + 1);
            Set<String> has = new HashSet<>();
            try {
                Class<?> c = Class.forName(u[0]);
                for (Method m : c.getDeclaredMethods()) has.add(m.getName());
                for (Field f : c.getDeclaredFields()) has.add(f.getName());
            } catch (ClassNotFoundException | LinkageError e) {
                gone.add(shortName);
                continue;
            }
            for (int i = 1; i < u.length; i++) if (!has.contains(u[i])) gone.add(shortName + "." + u[i]);
        }
        return gone;
    }

    /**
     * 우리 커널을 켤 수 있는 폰인지 묻는다. 쓸 것이 이 안드로이드에 다 있는지도 본다. 보호된 것만 되는 폰은 구글이 서명한 것만 켠다.
     *
     * @return 켤 수 있으면 true
     * @throws Absent      쓸 것이 없음
     * @throws IOException 물어보지 못함
     */
    boolean supported() throws IOException {
        Object manager = manager();
        List<String> wanted = absent(WANTED), needed = absent(NEEDED);
        if (!wanted.isEmpty()) Log.w(TAG, "이 안드로이드에 없음, 없어도 켬: " + wanted);
        if (!needed.isEmpty()) throw new Absent(String.join(", ", needed), null);
        return ((int) call(manager, "getCapabilities") & NON_PROTECTED) != 0;
    }

    /** 서비스의 Binder 자리에 대신할 것을 넣는다. 이미 넣은 서비스가 그대로면 아무 일 없다 */
    private void hook() throws IOException {
        Class<?> type = type(VM + "VirtualizationService");
        Object now = call(null, type, "getInstance", new Class<?>[0]);
        if (now == service) return;
        try {
            Object binder = take(now, "mBinder");
            Class<?> shape = Class.forName(RAW + "IVirtualizationService");
            InvocationHandler h = (proxy, method, args) -> {
                try {
                    return "createVm".equals(method.getName()) ? create(binder, method, args) : method.invoke(binder, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            };
            put(now, "mBinder", Proxy.newProxyInstance(shape.getClassLoader(), new Class<?>[] {shape}, h));
            service = now;
        } catch (ReflectiveOperationException e) {
            throw new IOException("IVirtualizationService", e);
        }
    }

    private synchronized Object create(Object binder, Method createVm, Object[] args) throws ReflectiveOperationException {
        if (edit == null) return createVm.invoke(binder, args);
        Object raw = args[0].getClass().getMethod("getRawConfig").invoke(args[0]);
        try {
            edit.apply(raw);
            edit = null;
            return made = createVm.invoke(binder, args);
        } finally {
            closeFiles(raw);
        }
    }

    /** 프레임워크는 넘기고 난 커널과 디스크의 fd 를 닫지 않는다. 남아 있으면 꺼진 디스크가 아직 열린 것으로 보인다 */
    private static void closeFiles(Object raw) {
        try {
            close(take(raw, "kernel"));
            close(take(raw, "initrd"));
            for (Object disk : (Object[]) take(raw, "disks")) close(take(disk, "image"));
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "넘긴 fd 를 닫지 못함", e);
        }
    }

    private static void close(Object fd) {
        try {
            if (fd != null) ((ParcelFileDescriptor) fd).close();
        } catch (IOException e) {
            Log.w(TAG, "fd 를 닫지 못함", e);
        }
    }

    private static RawEdit edit(VmSpec spec, ParcelFileDescriptor window, VmTrial trial) {
        return raw -> {
            Object file = make(RAW + "CustomMemoryBackingFile");
            put(file, "file", window);
            put(file, "rangeStart", spec.windowStart());
            put(file, "size", spec.sharedBytes());
            Object files = Array.newInstance(file.getClass(), 1);
            Array.set(files, 0, file);
            put(raw, "customMemoryBackingFiles", files);

            Object count = Class.forName(RAW + "CpuOptions$CpuTopology").getMethod("cpuCount", int.class).invoke(null, spec.cpus());
            Object cpus = make(RAW + "CpuOptions");
            put(cpus, "cpuTopology", count);
            put(raw, "cpuOptions", cpus);
            if (trial.boost()) Log.i(TAG, "시험: boostUclamp 를 켠 자리 " + boost(raw, cpus));
        };
    }

    /**
     * {@code boostUclamp} 를 켠다. 칸의 자리가 안드로이드마다 다르고, 없는 것도 있다.
     *
     * @param places 칸이 있을 만한 것들
     * @return 켠 것의 클래스 이름. 아무 데도 없으면 null
     */
    static String boost(Object... places) throws ReflectiveOperationException {
        for (Object o : places) {
            try {
                put(o, "boostUclamp", true);
                return o.getClass().getSimpleName();
            } catch (NoSuchFieldException e) { }   // 다음 자리를 본다
        }
        return null;
    }

    // ================= 켜기 =================

    private Object config(Object manager, VmSpec spec, VmTrial trial) throws IOException {
        String image = VM + "VirtualMachineCustomImageConfig";
        try {
            Object b = make(image + "$Builder");
            call(b, "setName", String.class, "pocketop");
            call(b, "setKernelPath", String.class, spec.kernel().getPath());
            call(b, "setInitrdPath", String.class, spec.initrd().getPath());
            for (String p : spec.params()) call(b, "addParam", String.class, p);
            for (String p : trial.params()) call(b, "addParam", String.class, p);
            Class<?> disk = type(image + "$Disk");
            for (File f : spec.disks()) call(b, "addDisk", disk, call(null, disk, "RWDisk", new Class<?>[] {String.class}, f.getPath()));
            if (spec.network()) {
                if (!(boolean) call(manager, "isFeatureEnabled", String.class, NETWORK)) throw new IOException("AVF has no network");
                call(b, "useNetwork", boolean.class, true);
            }

            Object c = type(VM + "VirtualMachineConfig$Builder").getConstructor(Context.class).newInstance(app);
            call(c, "setProtectedVm", boolean.class, false);
            call(c, "setMemoryBytes", long.class, (long) spec.memMb() << 20);
            call(c, "setCpuTopology", int.class, ONE_CPU);
            call(c, "setDebugLevel", int.class, DEBUG_FULL);
            call(c, "setVmOutputCaptured", boolean.class, true);
            call(c, "setCustomImageConfig", type(image), call(b, "build"));
            return call(c, "build");
        } catch (ReflectiveOperationException e) {
            throw new IOException("VirtualMachineConfig", e);
        }
    }

    @Override public synchronized Machine start(VmSpec spec, Events events) throws IOException {
        VmTrial trial = VmTrial.now();
        int nice = trial.enter(service != null);
        try {
            return start(spec, events, trial);
        } finally {
            trial.leave(nice);
        }
    }

    private Machine start(VmSpec spec, Events events, VmTrial trial) throws IOException {
        Object manager = manager();
        sweep(manager);
        ParcelFileDescriptor window = window(spec.sharedBytes());
        // 이름은 켤 때마다 다르게: 같은 이름이면 앞 것의 늦은 "멈춤" 이 새 것에 온다
        String name = NAME + System.currentTimeMillis();
        AvfMachine m = null;
        try {
            hook();
            made = null;
            edit = edit(spec, window, trial);
            Object vm = call(manager, manager.getClass(), "create", new Class<?>[] {String.class, type(VM + "VirtualMachineConfig")}, name, config(manager, spec, trial));
            m = new AvfMachine(vm, window, events);
            m.listen();
            try {
                call(vm, "run");
            } finally {
                m.made = made;
            }
            if (edit != null) throw new IOException("the window was not given to the virtual machine");
            m.readConsole();
            return m;
        } catch (IOException | RuntimeException e) {
            edit = null;
            if (m == null) window.close();
            else if (m.halt()) m.release();
            else throw new Left(m, e);
            throw e instanceof IOException io ? io : new IOException(e);
        }
    }

    /** 앞 것들이 남긴 AVF 의 폴더를 지운다. 켤 때마다 이름이 달라 쌓인다 */
    private void sweep(Object manager) {
        String[] old = new File(app.getDataDir(), "vm").list((dir, name) -> name.startsWith(NAME));
        if (old == null) return;
        for (String name : old) {
            try {
                call(manager, "delete", String.class, name);
            } catch (IOException e) {
                Log.w(TAG, "앞 가상 머신의 폴더를 지우지 못함: " + name, e);
            }
        }
    }

    /** 창으로 쓸 메모리. fd 를 꺼내는 공개 API 가 없어 묶음에 적었다 읽는다: {@code SharedMemory} 가 적는 것은 fd 하나다 */
    private static ParcelFileDescriptor window(long bytes) throws IOException {
        Parcel p = Parcel.obtain();
        try (SharedMemory m = SharedMemory.create("pocketop-window", (int) bytes)) {
            m.writeToParcel(p, 0);
            p.setDataPosition(0);
            ParcelFileDescriptor fd = p.readFileDescriptor();
            if (fd == null) throw new IOException("no fd in SharedMemory");
            return fd;
        } catch (ErrnoException e) {
            throw new IOException("SharedMemory", e);
        } finally {
            p.recycle();
        }
    }

    // ================= 켜진 것 =================

    /** 프레임워크는 콜백에서 가상 머신을 약하게만 붙잡으므로 이 객체가 살아 있어야 멈춤이 온다 */
    private static final class AvfMachine implements Machine {
        private final Object vm;
        private final ParcelFileDescriptor window;
        private final Events events;
        /** 만든 것의 Binder. 끼어든 자리를 거치지 않고 만들어졌으면 null */
        private volatile Object made;
        private volatile boolean over;

        AvfMachine(Object vm, ParcelFileDescriptor window, Events events) {
            this.vm = vm;
            this.window = window;
            this.events = events;
        }

        void listen() throws IOException {
            Class<?> shape = type(VM + "VirtualMachineCallback");
            Object callback = Proxy.newProxyInstance(shape.getClassLoader(), new Class<?>[] {shape}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "onStopped" -> {
                        over = true;
                        events.stopped((int) args[1]);
                    }
                    case "onError" -> Log.w(TAG, "AVF 의 오류 " + args[1] + ": " + args[2]);
                    case "hashCode" -> { return System.identityHashCode(proxy); }
                    case "equals" -> { return proxy == args[0]; }
                    case "toString" -> { return "PocketopVmCallback"; }
                    default -> { }
                }
                return null;
            });
            call(vm, vm.getClass(), "setCallback", new Class<?>[] {Executor.class, shape}, (Executor) Runnable::run, callback);
        }

        void readConsole() throws IOException {
            FileInputStream in = (FileInputStream) call(vm, "getConsoleOutput");
            new Thread(() -> {
                try {
                    byte[] b = new byte[8192];
                    StructPollfd p = new StructPollfd();
                    p.fd = in.getFD();
                    p.events = (short) OsConstants.POLLIN;
                    while (true) {
                        if (Os.poll(new StructPollfd[] {p}, CONSOLE_POLL_MS) == 0) {
                            if (over) return;
                            continue;
                        }
                        int n = in.read(b);
                        if (n < 0) return;
                        events.console(b, n);
                    }
                } catch (IOException | ErrnoException e) {
                    Log.w(TAG, "콘솔을 그만 읽음", e);
                }
            }, "vm-console").start();
        }

        @Override public ParcelFileDescriptor socket(int port) throws IOException {
            return (ParcelFileDescriptor) call(vm, "connectVsock", long.class, (long) port);
        }

        @Override public RelayLink dial(int port) throws IOException { return new FdLink(socket(port)); }

        @Override public ParcelFileDescriptor window() { return window; }

        @Override public void kill() {
            if (!halt()) return;
            over = true;
            events.stopped(KILLED);   // 콜백이 먼저 왔으면 아무 일 없다
        }

        /**
         * 끊는다. 프레임워크의 {@code stop} 은 {@code connectVsock} 과 같은 잠금을 써서 줄 선 부름을 다 기다리므로 Binder 에 바로
         * 말한다. 그래도 virtmgr 와의 연결이 하나뿐이라, 지금 답 없는 게스트에 거는 부름 하나는 기다린다: 커널의 한도로 2초쯤.
         *
         * @return 돌고 있지 않은 것을 보았으면 true. AOSP 의 {@code stop} 은 crosvm 이 끝난 뒤에 돌아온다
         */
        boolean halt() {
            Object raw = made;
            try {
                if (raw == null) call(vm, "stop");
                else call(raw, type(RAW + "IVirtualMachine"), "stop", new Class<?>[0]);
                return true;
            } catch (IOException e) {
                Log.i(TAG, "끊지 못했거나 끊을 것이 없음: " + e.getMessage());
            }
            try {
                if (raw == null) return (int) call(vm, "getStatus") != RUNNING;
                int now = (int) call(raw, type(RAW + "IVirtualMachine"), "getState", new Class<?>[0]);
                Class<?> states = type(RAW + "VirtualMachineState");
                return now == states.getField("DEAD").getInt(null) || now == states.getField("NOT_STARTED").getInt(null);
            } catch (IOException | ReflectiveOperationException e) {
                Log.w(TAG, "멈췄는지 물어보지 못함", e);
                return false;
            }
        }

        @Override public void release() {
            over = true;
            close(window);
        }
    }
}
