import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * 폰에서 셸 권한으로 도는 녹음기 (#96). tools/debug/sound-test.sh 가 빌드해 app_process 로 띄운다. 앱에는 들어가지 않는다.
 * args: app &lt;uid&gt; | mic 0, 초, 버릴 ms. 표준 출력: "snd1", 놓친 ms(4바이트), 16kHz 모노 s16. 다른 것이 나오면 실패한 까닭이다.
 *
 * <p>scrcpy 의 서버를 그대로 쓰지 않는 까닭: targetSdk 28 인 앱의 소리에는 안드로이드가 녹음 금지(FLAG_NO_MEDIA_PROJECTION)를 붙여
 * scrcpy 의 녹음에는 무음만 온다. allowPrivilegedPlaybackCapture 는 그것을 지나가는 대신 16kHz 모노까지만 준다.
 * 셸에서 안드로이드 API 를 부르는 준비(가짜 Context)는 scrcpy 의 것을 쓴다.
 *
 * <p>안드로이드 SDK 없이 빌드하려고 모두 리플렉션으로 부른다. 상수는 AOSP 의 값이다.
 */
public class SoundCapture {
    static final int RATE = 16000;
    static final String MEDIA = "android.media.", POLICY = "android.media.audiopolicy.";

    static Class<?> type(String name) throws Exception { return Class.forName(name); }

    static Object make(String name) throws Exception { return type(name).getConstructor().newInstance(); }

    static Object call(Object o, String name) throws Exception { return o.getClass().getMethod(name).invoke(o); }

    static Object call(Object o, String name, Class<?> t, Object a) throws Exception { return o.getClass().getMethod(name, t).invoke(o, a); }

    static Object format(int channel) throws Exception {
        Object f = make(MEDIA + "AudioFormat$Builder");
        call(f, "setEncoding", int.class, 2);   // ENCODING_PCM_16BIT
        call(f, "setSampleRate", int.class, RATE);
        call(f, "setChannelMask", int.class, channel);   // CHANNEL_IN_MONO (두 쓰임에서 값이 같다)
        return call(f, "build");
    }

    /** 그 uid 의 앱이 내는 소리. 듣는 쪽은 그대로 난다 */
    static Object app(Object context, int uid) throws Exception {
        Object rule = make(POLICY + "AudioMixingRule$Builder");
        Method add = rule.getClass().getMethod("addMixRule", int.class, Object.class);
        call(rule, "setTargetMixRole", int.class, 0);   // MIX_ROLE_PLAYERS
        add.invoke(rule, 4, uid);   // RULE_MATCH_UID
        for (int usage : new int[] {1, 14}) {   // USAGE_MEDIA(우분투), USAGE_GAME(스트리밍)
            Object attributes = call(call(make(MEDIA + "AudioAttributes$Builder"), "setUsage", int.class, usage), "build");
            add.invoke(rule, 1, attributes);   // RULE_MATCH_ATTRIBUTE_USAGE
        }
        call(rule, "allowPrivilegedPlaybackCapture", boolean.class, true);
        Object mix = type(POLICY + "AudioMix$Builder").getConstructor(type(POLICY + "AudioMixingRule")).newInstance(call(rule, "build"));
        call(mix, "setFormat", type(MEDIA + "AudioFormat"), format(16));
        call(mix, "setRouteFlags", int.class, 3);   // ROUTE_FLAG_LOOP_BACK_RENDER
        mix = call(mix, "build");
        Object policy = type(POLICY + "AudioPolicy$Builder").getConstructor(type("android.content.Context")).newInstance(context);
        call(policy, "addMix", type(POLICY + "AudioMix"), mix);
        policy = call(policy, "build");
        Method register = type(MEDIA + "AudioManager").getDeclaredMethod("registerAudioPolicyStatic", type(POLICY + "AudioPolicy"));
        register.setAccessible(true);
        int code = (Integer) register.invoke(null, policy);
        if (code != 0) throw new IllegalStateException("registerAudioPolicy " + code);
        return call(policy, "createAudioRecordSink", type(POLICY + "AudioMix"), mix);   // 프로세스가 끝나면 시스템이 정책을 푼다
    }

    static Object mic(Object context) throws Exception {
        Object b = make(MEDIA + "AudioRecord$Builder");
        if (type("android.os.Build$VERSION").getField("SDK_INT").getInt(null) >= 31) call(b, "setContext", type("android.content.Context"), context);
        call(b, "setAudioSource", int.class, 9);   // UNPROCESSED: 잡음 제거가 시험음을 지우지 않게
        call(b, "setAudioFormat", type(MEDIA + "AudioFormat"), format(16));
        call(b, "setBufferSizeInBytes", int.class, RATE);   // 0.5초
        return call(b, "build");
    }

    static byte[] record(String[] args) throws Exception {
        type("android.os.Looper").getMethod("prepareMainLooper").invoke(null);
        type("com.genymobile.scrcpy.Workarounds").getMethod("apply").invoke(null);
        Object context = type("com.genymobile.scrcpy.FakeContext").getMethod("get").invoke(null);
        Object recorder = args[0].equals("app") ? app(context, Integer.parseInt(args[1])) : mic(context);
        int skip = Integer.parseInt(args[3]) * RATE / 1000 * 2;
        byte[] all = new byte[skip + Integer.parseInt(args[2]) * RATE * 2];
        Method read = recorder.getClass().getMethod("read", byte[].class, int.class, int.class);
        call(recorder, "startRecording");
        long start = 0, late = 0;
        for (int at = 0; at < all.length; ) {
            int n = (Integer) read.invoke(recorder, all, at, Math.min(RATE / 50 * 2, all.length - at));
            if (n <= 0) throw new IllegalStateException("AudioRecord.read " + n);
            at += n;
            if (at < skip) continue;
            // 받은 양이 시계보다 늦어진 만큼이 녹음이 놓친 것이다
            long ms = System.nanoTime() / 1000000 - at / 2 * 1000L / RATE;
            if (start == 0) start = ms;
            late = ms - start;
        }
        call(recorder, "release");
        int lost = (int) Math.max(0, late);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {'s', 'n', 'd', '1', (byte) (lost >> 24), (byte) (lost >> 16), (byte) (lost >> 8), (byte) lost});
        out.write(all, skip, all.length - skip);
        return out.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        OutputStream out = new FileOutputStream(FileDescriptor.out);
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        System.setOut(new PrintStream(said, true));
        System.setErr(System.out);
        try {
            out.write(record(args));
        } catch (Throwable t) {
            Throwable why = t instanceof InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            out.write((why + "\n" + said).getBytes("UTF-8"));
        }
        Runtime.getRuntime().halt(0);
    }
}
