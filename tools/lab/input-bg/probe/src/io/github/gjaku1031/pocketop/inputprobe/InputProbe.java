package io.github.gjaku1031.pocketop.inputprobe;

import io.github.gjaku1031.pocketop.connectrace.DoorAuth;
import io.github.gjaku1031.pocketop.shellinput.InputDoor;
import io.github.gjaku1031.pocketop.shellinput.InputWire;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 입력 상주(ADR-0037)의 실기용 상대: 앱 대신 입력 문에 붙어 쥐라고 하고, 받은 것을 센다. 배포물이 아니다.
 * 앱의 소스(DoorAuth·InputDoor·InputWire)를 그대로 같이 컴파일한다 (build.sh): 문과 바이트 형식이 앱과 같다.
 * <pre>
 * CLASSPATH=/data/local/tmp/inputprobe.jar app_process /system/bin io.github.gjaku1031.pocketop.inputprobe.InputProbe 토큰 초 [낱말…]
 *   show       받은 사건을 하나씩 찍는다 (가상 장치로 시험할 때만: 친 키가 화면에 남는다)
 *   keys·mice  키보드만·마우스만 쥐라고 한다 (없으면 둘 다)
 *   mute       "살아 있다" 를 보내지 않는다 (상주가 3초 뒤에 놓고 끊는지)
 *   norelease  끝에 놓으라고 하지 않고 그냥 끊는다 (끊김을 보고 놓는지)
 *   quit       끝에 상주를 끝낸다
 * </pre>
 * 상주는 상대의 uid 를 본다: 이것은 셸로 도니 상주를 띄울 때 앱 uid 자리에 2000 을 준다.
 * 멈춘 앱은 밖에서 만든다: {@code kill -STOP <이 프로세스>} (3초 뒤에 놓는지), {@code kill -9} (바로 놓는지).
 */
public final class InputProbe {
    private InputProbe() { }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("쓰는 법: InputProbe <토큰> <초> [show] [keys|mice] [mute] [norelease] [quit]");
            System.exit(2);
        }
        String token = args[0];
        int seconds = Integer.parseInt(args[1]);
        List<String> flags = List.of(args).subList(2, args.length);
        boolean show = flags.contains("show"), mute = flags.contains("mute");

        int port = DoorAuth.readPort(InputDoor.PORT_FILE);
        if (port < 0) {
            System.out.println("문의 포트를 모름 (" + InputDoor.PORT_FILE + "): 상주가 떠 있나");
            System.exit(1);
        }
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.setTcpNoDelay(true);
            s.setSoTimeout(3000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            DoorAuth.Refusal no = InputDoor.join(in, out, token);
            if (no != null) {
                System.out.println("문에 붙지 못함: " + no);
                System.exit(1);
            }
            s.setSoTimeout(0);
            System.out.println("붙음 (포트 " + port + "). 쥐라고 함" + (mute ? ", 살아 있다는 말은 보내지 않음" : ""));
            Counter counter = new Counter(show);
            Thread reader = new Thread(() -> read(in, counter), "probe-read");
            reader.setDaemon(true);
            reader.start();
            int kinds = flags.contains("keys") ? InputWire.KEYBOARD : flags.contains("mice") ? InputWire.MOUSE : InputWire.KEYBOARD | InputWire.MOUSE;
            out.write(new byte[]{InputWire.HOLD, (byte) kinds});
            out.flush();
            for (int i = 0; i < seconds && reader.isAlive(); i++) {
                Thread.sleep(1000);
                if (!mute) {
                    out.write(InputWire.ALIVE);
                    out.flush();
                }
                System.out.println(counter.second());
            }
            if (!reader.isAlive()) {
                System.out.println("상주가 연결을 끊음");
            } else if (flags.contains("quit")) {
                out.write(InputWire.QUIT);
                out.flush();
                reader.join(2000);
                System.out.println(reader.isAlive() ? "끝내라고 했는데 연결이 남아 있음" : "상주를 끝냄");
            } else if (!flags.contains("norelease")) {
                out.write(InputWire.RELEASE);
                out.flush();
                Thread.sleep(300);
                System.out.println("놓으라고 함");
            }
            System.out.println(counter.total());
        }
    }

    private static void read(InputStream in, Counter counter) {
        InputWire.Decoder decoder = new InputWire.Decoder();
        byte[] buf = new byte[4096];
        try {
            int n;
            while ((n = in.read(buf)) > 0) decoder.feed(buf, 0, n, counter);
        } catch (java.io.IOException e) {
            System.out.println("읽기가 끝남: " + e);
        }
    }

    /** 받은 것을 세고, 상주가 읽은 때부터 여기 닿기까지의 시간을 모은다 */
    private static final class Counter implements InputWire.Sink {
        private final boolean show;
        private final List<Long> lagUs = new ArrayList<>();
        private int events, sinceLast;

        Counter(boolean show) { this.show = show; }

        @Override public synchronized void event(int device, int type, int code, int value, long timeNs) {
            events++;
            sinceLast++;
            lagUs.add((System.nanoTime() - timeNs) / 1000);
            if (show) System.out.println("  사건 장치" + device + " type=" + type + " code=" + code + " value=" + value);
        }

        @Override public void state(int state, int open, int grabbed, int chords) {
            String name = state == InputWire.IDLE ? "쉼" : state == InputWire.HOLDING ? "쥠" : "지켜봄(단축키로 놓음)";
            System.out.println("상태: " + name + ", 열린 장치 " + open + ", 독점 " + grabbed);
        }

        @Override public void device(int index, int kind, boolean present, String descriptor) {
            String what = ((kind & InputWire.KEYBOARD) != 0 ? "키보드" : "") + ((kind & InputWire.MOUSE) != 0 ? "마우스" : "");
            System.out.println("장치" + index + " " + what + (present ? " 붙음(독점), 이름표 " + (descriptor.isEmpty() ? "모름" : descriptor) : " 빠짐"));
        }

        @Override public void counts(int[] counts) { System.out.println("상주의 누적 수: " + java.util.Arrays.toString(counts)); }

        synchronized String second() {
            String line = "  1초 동안 사건 " + sinceLast + "개";
            sinceLast = 0;
            return line;
        }

        synchronized String total() {
            if (lagUs.isEmpty()) return "받은 사건 없음";
            List<Long> sorted = new ArrayList<>(lagUs);
            Collections.sort(sorted);
            return "받은 사건 " + events + "개, 상주가 읽은 때부터 닿기까지 p50 " + sorted.get(sorted.size() / 2) + "us · p95 "
                    + sorted.get(Math.min(sorted.size() - 1, sorted.size() * 95 / 100)) + "us · 가장 김 " + sorted.get(sorted.size() - 1) + "us";
        }
    }
}
