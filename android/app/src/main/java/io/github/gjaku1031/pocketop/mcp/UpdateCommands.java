package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.command.Grade;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;

/**
 * 업데이트 명령 (#301 기능 표 "업데이트 확인·받기·채널 → MCP / 설치는 폰", "업데이트 토큰 → 폰 모달").
 * 토큰은 MCP 인자로 받지 않는다: {@code update_token_set} 이 폰 모달로 받아 Pocketop 안에서만 저장한다 (ADR-0013 개정).
 * 토큰 지우기는 위험한 명령이다 (폰 모달의 '허용' 뒤에만). 채널은 설정이다: {@code settings_set updateChannel} (#28, ADR-0039).
 */
public final class UpdateCommands {
    /** 업데이트 일꾼. 운영은 update.Updater (메인 스레드) */
    public interface Port {
        /** 지금 상태 여러 줄: 깔린 판, 새 버전·받기·설치 상태, 토큰 */
        String status();
        /** 최신 릴리스를 확인하고 끝난 뒤의 상태를 돌려준다 */
        String check() throws InterruptedException;
        /** 지금 단계: idle·checking·latest·available·downloading·ready·installing·failed */
        String phase();
        /** 받는 중이면 진행률 0~100 */
        int percent();
        /** 새 버전의 판 번호 (모르면 0) */
        int newVersion();
        /** 새 버전 받기를 시작한다 */
        void download();
        /** 받아 둔 APK 의 설치를 시작한다: 시스템 설치 확인 창이 필요하다 */
        void install();
        /** 설치 확인 창을 다시 여는 요청을 Pocketop 알림에 세운다 (Pocketop 이 앞에 없으면 확인 창이 저절로 뜨지 못한다) */
        void askInstall(int version);
        /** 설치가 끝났거나 그만뒀다: 그 요청을 거둔다 */
        void installOver();
        boolean hasToken();
        /** 토큰을 저장한다 (Keystore 로 암호화). 저장하지 못하면 IOException */
        void saveToken(char[] token) throws IOException, InterruptedException;
        void clearToken();
    }

    private UpdateCommands() { }

    public static void add(Commands cs, Port port, Jobs jobs) {
        cs.add(Command.of("update_status", Texts.get(R.string.update_status_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.update_status_desc))
                .readOnly()
                .body(call -> Reply.ok(port.status())));
        cs.add(Command.of("update_check", Texts.get(R.string.update_check_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.update_check_desc))
                .body(call -> Reply.ok(port.check())));
        cs.add(Command.of("update_download", Texts.get(R.string.update_download_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.update_download_desc))
                .task()
                .body(call -> {
                    String ph = port.phase();
                    if (ph.equals("ready")) return Reply.ok(Texts.get(R.string.update_already, port.newVersion()));
                    if (!ph.equals("available")) return Reply.fail(Texts.get(R.string.update_none, port.status()));
                    port.download();
                    int last = -1;
                    for (int i = 0; i < 3600; i++) {
                        ph = port.phase();
                        if (!ph.equals("downloading")) break;
                        int pc = port.percent();
                        if (pc != last) { call.progress(Texts.get(R.string.update_downloading, pc)); last = pc; }
                        Thread.sleep(500);
                    }
                    return ph.equals("ready") ? Reply.ok(Texts.get(R.string.update_downloaded, port.newVersion()))
                            : Reply.fail(Texts.get(R.string.update_not_downloaded, port.status()));
                }));
        cs.add(Command.of("update_install", Texts.get(R.string.update_install_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.update_install_desc))
                .scheduled()
                .body(call -> {
                    if (!port.phase().equals("ready")) return Reply.fail(Texts.get(R.string.update_not_ready, port.status()));
                    int version = port.newVersion();
                    return jobs.schedule(Texts.get(R.string.update_install_title), job -> {
                        // 설치되면 프로세스가 내려가 결과를 적을 수 없다: 다시 뜬 Pocketop 이 제 판을 보고 적는다
                        job.expectVersion(version, Texts.get(R.string.update_waiting, version));
                        port.install();
                        port.askInstall(version);
                        try {
                            for (int i = 0; i < 1300; i++) {   // Updater 가 10분 뒤 세션을 버린다
                                Thread.sleep(500);
                                String ph = port.phase();
                                if (i > 4 && !ph.equals("installing")) return Texts.get(R.string.update_not_installed, port.status());
                            }
                        } finally { port.installOver(); }
                        return Texts.get(R.string.update_no_answer, port.status());
                    });
                }));
        cs.add(Command.of("update_token_set", Texts.get(R.string.update_token_set_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.token_set_desc))
                .body(call -> {
                    call.progress(Texts.get(R.string.token_waiting));
                    char[] token = call.secret(Texts.get(R.string.update_token_set_title), Texts.get(R.string.update_token_hint));
                    if (token == null) return Reply.fail(Texts.get(R.string.token_missing, Phone.WAIT_MINUTES));
                    try {
                        port.saveToken(token);
                    } finally {
                        java.util.Arrays.fill(token, '\0');
                    }
                    return Reply.ok(Texts.get(R.string.update_token_saved, port.check()));
                }));
        cs.add(Command.of("update_token_clear", Texts.get(R.string.update_token_clear_title))
                .desc(Texts.get(R.string.update_token_clear_desc))
                .dangerous()
                .body(call -> {
                    if (!port.hasToken()) return Reply.ok(Texts.get(R.string.update_token_none));
                    port.clearToken();
                    return Reply.ok(Texts.get(R.string.update_token_cleared));
                }));
    }
}
