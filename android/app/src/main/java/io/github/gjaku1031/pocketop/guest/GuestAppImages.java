package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.GuestLanguage;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * AppImage 명령이 우분투에서 하는 일: 게스트의 {@code pocketop-appimage} 를 돌리고 그 답을 받는다 (ADR-0077).
 * 묻기·풀기·메뉴는 모두 그 스크립트가 한다. 파일 관리자에서 연 것은 앱을 지나지 않는다.
 */
public final class GuestAppImages {
    private static final String SCRIPT = "/usr/local/bin/pocketop-appimage";

    private GuestAppImages() { }

    /**
     * 스크립트를 한 번 돌리고 끝을 기다린다. 파일을 읽고 지우는 일이라 메인 스레드에서 부르지 않는다.
     *
     * @param args 스크립트의 낱말: {@code ask <게스트의 절대 경로>}, {@code list}, {@code only-copy <id>}, {@code remove <id>}
     * @return 스크립트의 답. 터미널에 보일 영어 글이다 (여러 줄일 수 있다)
     * @throws IOException 우분투를 쓸 수 없거나 스크립트가 거절했다. 거절한 이유는 {@link ShownFailure} 의 글이다
     * @throws InterruptedException 기다리다 끊겼다
     */
    public static String run(String... args) throws IOException, InterruptedException {
        String busy = GuestWork.PROCESS.now();
        if (busy != null) throw new ShownFailure(Texts.get(R.string.ubuntu_work_busy, busy));
        if (!GuestState.read().stage1Done()) throw new ShownFailure(Texts.get(R.string.favourite_no_ubuntu));
        String[] all = new String[args.length + 1];
        all[0] = SCRIPT;
        System.arraycopy(args, 0, all, 1, args.length);
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/python3", all);
        pb.environment().put("XDG_RUNTIME_DIR", "/run/pocketop");
        pb.environment().remove(GuestLanguage.VARIABLE);   // ask 가 띄우는 창과 그 프로그램은 데스크탑의 언어를 따른다
        pb.redirectInput(new File("/dev/null")).redirectError(new File("/dev/null"));
        Process p = pb.start();
        String text;
        try (InputStream in = p.getInputStream()) { text = new String(GuestFiles.readAll(in), StandardCharsets.UTF_8).trim(); }
        int code = p.waitFor();
        if (code == 0) return text;
        if (code == 1 && !text.isEmpty()) throw new ShownFailure(text);
        throw new IOException("pocketop-appimage: 끝 코드 " + code);
    }
}
