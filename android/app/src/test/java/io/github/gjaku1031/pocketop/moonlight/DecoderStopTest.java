package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.os.HandlerThread;
import android.view.Surface;

import com.limelight.LimeLog;
import com.limelight.binding.video.CrashListener;
import com.limelight.binding.video.MediaCodecDecoderRenderer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * 디코더를 복구하는 중에 멈춰도 멈추는 쪽(메인 스레드의 pocketopSetRenderTarget)이 서지 않는지. 진짜 디코더는 폰에서만 돌아,
 * 생성자를 부르지 않고 만든 렌더러에 세 스레드(입력·렌더·박자)의 몫을 시험이 대신 한다. 잠금과 기다림은 진짜 코드다.
 */
class DecoderStopTest {
    private static final int NONE = 0, FLUSH = 1, RESTART = 2, RESET = 3;
    /** 상류의 CR_FLAG_* */
    private static final int INPUT = 1, RENDER = 2, VSYNC = 4;
    private static final long HUNG_MS = 5_000;

    private static Object unsafe;
    private MediaCodecDecoderRenderer renderer;
    private final AtomicReference<Exception> crash = new AtomicReference<>();
    private final Logger log = Logger.getLogger(LimeLog.class.getName());
    private Handler hook;

    /** 안드로이드의 컴파일 바탕에는 sun.misc 가 없어 이름으로 부른다 (시험은 JDK 에서 돈다) */
    private static Object unsafe(String method, Class<?>[] types, Object... args) throws Exception {
        Class<?> u = Class.forName("sun.misc.Unsafe");
        if (unsafe == null) {
            Field f = u.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            unsafe = f.get(null);
        }
        return u.getMethod(method, types).invoke(unsafe, args);
    }

    private static <T> T blank(Class<T> type) throws Exception {
        return type.cast(unsafe("allocateInstance", new Class<?>[]{Class.class}, type));
    }

    /** 시험용 android.jar 의 안드로이드 판 번호는 0 이고 final 이라 메모리에 쓴다. 0 이면 CodecException 과 HDR 의 갈래를 타지 않는다 */
    private static void androidVersion(int sdk) throws Exception {
        Field f = Build.VERSION.class.getField("SDK_INT");
        Class<?>[] at = {Field.class};
        unsafe("putInt", new Class<?>[]{Object.class, long.class, int.class}, unsafe("staticFieldBase", at, f), unsafe("staticFieldOffset", at, f), sdk);
    }

    private static Field field(String name) throws Exception {
        Field f = MediaCodecDecoderRenderer.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private Object get(String name) throws Exception { return field(name).get(renderer); }

    private void set(String name, Object value) throws Exception { field(name).set(renderer, value); }

    private AtomicInteger type() throws Exception { return (AtomicInteger) get("codecRecoveryType"); }

    @BeforeEach void 렌더러() throws Exception {
        androidVersion(34);
        renderer = blank(MediaCodecDecoderRenderer.class);
        set("codecRecoveryMonitor", new Object());
        set("codecRecoveryType", new AtomicInteger(NONE));
        set("pocketopSurfaceLock", new Object());
        set("hdrMetadataLock", new Object());
        set("outputBufferQueue", new LinkedBlockingQueue<Integer>());
        for (String csd : List.of("vpsBuffers", "spsBuffers", "ppsBuffers")) set(csd, new ArrayList<byte[]>());
        set("pocketopLowLatencySummary", "");
        set("pocketopSetupDone", true);
        set("configuredFormat", blank(MediaFormat.class));
        set("videoDecoder", blank(MediaCodec.class));
        set("crashListener", (CrashListener) crash::set);
        // 오류를 적는 자리가 상류의 "멈추는 중인가" 와 "복구를 건다" 사이다. 시험은 거기서 멈추기를 끼워 넣는다
        log.setUseParentHandlers(false);
    }

    @AfterEach void 되돌림() throws Exception {
        androidVersion(0);
        if (hook != null) log.removeHandler(hook);
        log.setUseParentHandlers(true);
    }

    private boolean call(String name, Class<?> arg, Object value) {
        try {
            Method m = MediaCodecDecoderRenderer.class.getDeclaredMethod(name, arg);
            m.setAccessible(true);
            return (boolean) m.invoke(renderer, value);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** 그 스레드가 디코더에서 오류를 받았다 */
    private void fault() {
        try {
            call("handleDecoderException", IllegalStateException.class, blank(MediaCodec.CodecException.class));
        } catch (Exception e) { throw new AssertionError(e); }
    }

    /** 그 스레드가 복구에 참여하는 자리까지 왔다 */
    private boolean recover(int who) { return call("doCodecRecoveryIfRequired", int.class, who); }

    /** 렌더러가 아는 스레드로 띄운다. 박자 스레드의 자리에는 HandlerThread 만 들어간다 */
    private Thread start(int who, Runnable body) throws Exception {
        Thread t;
        if (who == VSYNC) {
            HandlerThread h = new HandlerThread("vsync") { @Override public void run() { body.run(); } };
            set("choreographerHandlerThread", h);
            t = h;
        } else {
            t = new Thread(body, who == INPUT ? "input" : "render");
            if (who == RENDER) set("rendererThread", t);
        }
        t.setDaemon(true);
        return t;
    }

    /** 입력 스레드는 프레임을 넣는 동안 Surface 잠금을 쥔다 (submitDecodeUnit) */
    private Runnable locked(int who, Runnable body) throws Exception {
        Object surface = get("pocketopSurfaceLock");
        return who != INPUT ? body : () -> { synchronized (surface) { body.run(); } };
    }

    /** 메인 스레드: 모니터가 뽑혔다. 끊기도 같은 길로 시작한다 */
    private Thread unplug() {
        Thread main = new Thread(() -> renderer.pocketopSetRenderTarget(null, 0), "main");
        main.setDaemon(true);
        return main;
    }

    private void assertStopped(Thread main) throws Exception {
        main.join(HUNG_MS);
        assertFalse(main.isAlive(), "메인 스레드가 섰다: " + List.of(main.getStackTrace()));
        assertEquals(NONE, type().get());
        assertEquals(0, get("codecRecoveryThreadQuiescedFlags"));
        assertNull(get("videoDecoder"));
        assertNull(crash.get());
    }

    /**
     * late 스레드가 "멈추는 중이 아니다" 를 보고 복구를 걸기 전에 메인 스레드가 끼어든다. 메인이 더 가지 못하고 기다리게 된 뒤에 late 가 이어 간다.
     *
     * @param late  오류를 받은 스레드
     * @param other 그때 복구에 참여하러 온 다른 스레드, 없으면 0. 나머지는 이미 멈춘 것을 보고 나갔다
     */
    private void stopBetweenCheckAndRequest(int late, int other) throws Exception {
        Thread main = unplug();
        Field stopping = field("stopping");
        CountDownLatch requested = new CountDownLatch(1);
        Thread broken = start(late, locked(late, () -> { fault(); requested.countDown(); recover(late); }));
        hook = new Handler() {
            @Override public void publish(LogRecord r) {
                if (Thread.currentThread() != broken || main.getState() != Thread.State.NEW) return;
                main.start();
                boolean interrupted = false;   // 멈추는 쪽은 렌더 스레드를 깨운다. 그 표시는 돌려놓는다
                // 잠깐 막힌 것(클래스 읽기 등)이 아니라 정말 기다리는 것인지 세 번 이어서 본다
                for (int still = 0; still < 3; ) {
                    Thread.State s = main.getState();
                    boolean waits = s == Thread.State.BLOCKED || s == Thread.State.WAITING || s == Thread.State.TERMINATED;
                    try {
                        still = waits && stopping.getBoolean(renderer) ? still + 1 : 0;
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        interrupted = true;
                    } catch (IllegalAccessException e) { throw new AssertionError(e); }
                }
                if (interrupted) Thread.currentThread().interrupt();
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        log.addHandler(hook);
        Thread second = other == 0 ? null : start(other, () -> {
            try { requested.await(); } catch (InterruptedException e) { return; }
            recover(other);
        });
        if (second != null) second.start();
        broken.start();
        broken.join(HUNG_MS);
        assertStopped(main);
        assertFalse(broken.isAlive(), "오류를 받은 스레드가 오지 않을 스레드를 기다린다");
    }

    @Test void 입력_스레드가_멈춘_뒤에_복구를_걸지_않는다() throws Exception { stopBetweenCheckAndRequest(INPUT, 0); }

    @Test void 박자_스레드가_멈춘_뒤에_복구를_걸지_않는다() throws Exception { stopBetweenCheckAndRequest(VSYNC, 0); }

    @Test void 렌더_스레드의_늦은_오류가_박자_스레드를_세우지_않는다() throws Exception { stopBetweenCheckAndRequest(RENDER, VSYNC); }

    @Test void 입력_스레드의_늦은_오류가_박자_스레드를_세우지_않는다() throws Exception { stopBetweenCheckAndRequest(INPUT, VSYNC); }

    @Test void 멈춘_뒤에_온_HDR_소식은_복구를_걸지_않는다() throws Exception {
        renderer.prepareForStop();
        renderer.setHdrMode(true, new byte[]{1});
        assertEquals(NONE, type().get());
        Thread vsync = start(VSYNC, () -> recover(VSYNC));
        vsync.start();
        Thread main = unplug();
        main.start();
        assertStopped(main);
    }

    /** 연결이 맺어지다 실패해 네이티브가 stop() 을 불렀고, Surface 잠금 앞까지 왔다. 잠금은 부른 쪽이 쥐고 있다 */
    private Thread stopUpToLock() throws Exception {
        Thread connection = new Thread(renderer::stop, "connection");
        connection.setDaemon(true);
        connection.start();
        Field stopping = field("stopping");
        for (int still = 0; still < 3; Thread.sleep(10)) {
            still = connection.getState() == Thread.State.BLOCKED && stopping.getBoolean(renderer) ? still + 1 : 0;
        }
        return connection;
    }

    @Test void 연결이_멈추는_사이에_새_Surface_로_뜬_스레드도_끝난다() throws Exception {
        Field stopping = field("stopping");
        Thread connection, render;
        synchronized (get("pocketopSurfaceLock")) {
            connection = stopUpToLock();
            // 메인 스레드가 먼저 잠그고 디코더를 새로 만든 참이다 (진짜 코덱이 있어야 해서 그 끝의 상태만 만든다)
            stopping.setBoolean(renderer, false);
            render = start(RENDER, () -> {
                try { while (!stopping.getBoolean(renderer)) recover(RENDER); } catch (IllegalAccessException e) { throw new AssertionError(e); }
            });
            render.start();
        }
        connection.join(HUNG_MS);
        assertFalse(connection.isAlive(), "잠금을 쥔 채 끝나라는 말을 듣지 못한 스레드를 기다린다");
        assertFalse(render.isAlive());
        Thread main = unplug();
        main.start();
        assertStopped(main);
    }

    @Test void 연결이_멈추기_시작하면_새_Surface_에_디코더를_만들지_않는다() throws Exception {
        Thread connection;
        synchronized (get("pocketopSurfaceLock")) {
            connection = stopUpToLock();
            assertTrue(renderer.pocketopSetRenderTarget(blank(Surface.class), 60), "만들려다 실패한 것이 아니라 만들지 않는다");
            assertTrue(field("stopping").getBoolean(renderer));
        }
        connection.join(HUNG_MS);
        assertFalse(connection.isAlive());
        assertTrue(renderer.pocketopSetRenderTarget(blank(Surface.class), 60), "stop() 이 끝난 뒤, cleanup() 앞");
        assertTrue(field("stopping").getBoolean(renderer));
        assertNull(get("rendererThread"));
        assertNull(get("videoDecoder"));
    }

    @Test void 복구를_기다리던_스레드는_멈추면_나온다() throws Exception {
        for (int who : new int[]{INPUT, VSYNC}) {
            렌더러();
            type().set(RESET);
            Thread waits = start(who, locked(who, () -> recover(who)));
            if (who == INPUT) start(VSYNC, () -> { });   // 띄우지 않은 스레드: 자리만 있고 오지 않는다
            waits.start();
            while (waits.getState() != Thread.State.TIMED_WAITING) Thread.sleep(5);
            Thread main = unplug();
            main.start();
            assertStopped(main);
            waits.join(HUNG_MS);
            assertFalse(waits.isAlive());
        }
    }

    /** PC 가 보낸 머리 정보가 디코더의 입력 버퍼보다 크면, 버퍼를 넘겨 쓰다 죽는 대신 디코더의 실패로 알린다 */
    @Test void 머리_정보가_입력_버퍼보다_크면_디코더의_실패다() throws Exception {
        set("nextInputBuffer", java.nio.ByteBuffer.allocate(10));
        for (String csd : List.of("vpsBuffers", "spsBuffers")) set(csd, new ArrayList<>(List.of(new byte[6])));
        java.lang.reflect.Method put = MediaCodecDecoderRenderer.class.getDeclaredMethod("putCsdIntoNextInputBuffer");
        put.setAccessible(true);
        // 던지는 것은 RendererException 이지만, 그 글을 만드는 데 진짜 디코더의 값이 있어야 해 여기서는 알림만 본다
        org.junit.jupiter.api.Assertions.assertThrows(java.lang.reflect.InvocationTargetException.class, () -> put.invoke(renderer));
        assertTrue(crash.get() instanceof IllegalArgumentException, "버퍼를 넘겨 쓰기 전에 알린다");
    }

    @Test void 멈추지_않았으면_전처럼_셋이_모여_복구한다() throws Exception {
        fault();
        assertEquals(RESET, type().get(), "되살릴 수 없는 오류");
        renderer.setHdrMode(true, new byte[]{1});
        assertEquals(RESET, type().get(), "더 센 복구를 낮추지 않는다");
        type().set(NONE);
        renderer.setHdrMode(false, null);
        assertEquals(RESTART, type().get());

        type().set(FLUSH);
        List<Thread> all = new ArrayList<>();
        AtomicInteger recovered = new AtomicInteger();
        for (int who : new int[]{INPUT, RENDER, VSYNC}) all.add(start(who, locked(who, () -> { if (recover(who)) recovered.incrementAndGet(); })));
        for (Thread t : all) t.start();
        for (Thread t : all) {
            t.join(HUNG_MS);
            assertFalse(t.isAlive(), t.getName());
        }
        assertEquals(3, recovered.get());
        assertEquals(NONE, type().get());
        assertEquals(0, get("codecRecoveryThreadQuiescedFlags"));
    }

    @Test void 차례를_섞어도_서지_않는다() throws Exception {
        Random random = new Random(1086);
        for (int i = 0; i < 200; i++) {
            렌더러();
            Field stopping = field("stopping"), tries = field("codecRecoveryAttempts");
            Thread[] all = new Thread[4];
            int n = 0;
            for (int who : new int[]{INPUT, RENDER, VSYNC}) {
                Random mine = new Random(random.nextLong());
                Runnable once = locked(who, () -> {
                    try {
                        if (stopping.getBoolean(renderer)) return;
                        tries.setInt(renderer, 0);   // 여기서는 열 번을 넘겨도 포기하지 않는다
                    } catch (IllegalAccessException e) { throw new AssertionError(e); }
                    if (mine.nextInt(3) == 0) fault();
                    recover(who);
                });
                all[n++] = start(who, () -> {
                    try { while (!stopping.getBoolean(renderer)) once.run(); } catch (IllegalAccessException e) { throw new AssertionError(e); }
                });
            }
            all[n] = new Thread(() -> {
                for (int k = 0; k < 20; k++) renderer.setHdrMode(k % 2 == 0, new byte[]{(byte) k});
            }, "control");
            all[n].setDaemon(true);
            for (Thread t : all) t.start();
            TimeUnit.MICROSECONDS.sleep(random.nextInt(1500));
            Thread main = unplug();
            main.start();
            assertStopped(main);
            for (Thread t : all) {
                t.join(HUNG_MS);
                assertFalse(t.isAlive(), t.getName() + " (" + i + "번째)");
            }
        }
    }
}
