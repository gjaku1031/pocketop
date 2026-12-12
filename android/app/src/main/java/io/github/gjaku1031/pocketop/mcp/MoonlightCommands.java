package io.github.gjaku1031.pocketop.mcp;

import java.util.Map;

/**
 * 문라이트 명령 (#301 기능 표 "문라이트 화질·주소·PC 추가/지우기/세션 끝내기·페어링 → MCP").
 * 폰 덱 문라이트 페이지에는 PC 고르기·붙기·끊기만 남는다 (PC 커서 맞추기 단추는 #400 에서 걷어냈다). 스트림의 규칙은 {@code moonlight.MoonlightStream} 그대로다.
 */
public final class MoonlightCommands {
    /** 문라이트 스트림. 운영은 Session 의 MoonlightStream (메인 스레드) */
    public interface Port {
        /** 상태 한 줄 (붙음·끊김·페어링 중, 고른 PC) */
        String status();
        /** 화질 설정: 키 → {지금 값(없으면 ""), 설명·넣을 수 있는 값} */
        Map<String, String[]> settings();
        /** 화질 설정 하나를 바꾼다 (빈 값 = 기본으로). 맞지 않는 값이면 false. 다음 연결부터 */
        boolean set(String key, String value);
        /** 디버그 명령 moon 과 같은 한 줄 명령 (address·quit·disconnect 등). 답 */
        String command(String line);
        /** 페어링한 PC 들 한 줄씩 (고른 PC 는 * 표) */
        String pcs();
        /** 이름·주소·UUID 로 PC 를 골라 지운다. 답 (없으면 null) */
        String forget(String pc);
        /** 그 주소의 PC 와 페어링을 시작한다. 돌려주는 값: PC 에서 넣을 PIN. 시작하지 못하면 IOException */
        String startPairing(String address) throws java.io.IOException;
        /** 페어링이 아직 도는 중인지 */
        boolean pairing();
        /** 마지막으로 시작한 페어링이 됐는지 (상태 글은 언어마다 다르고 바로 연결 글로 바뀐다) */
        boolean paired();
        /** 페어링이 끝났다: 폰 모달의 PIN 을 거둔다 */
        void pairingOver();
    }

    private MoonlightCommands() { }

    public static void add(Commands cs, Port port) {
        cs.add(Command.of("moonlight_status", "문라이트 상태")
                .desc("문라이트 스트림의 상태(붙음·끊김), 페어링한 스트림 PC 목록과 고른 PC, 화질 설정의 지금 값.")
                .readOnly()
                .body(call -> {
                    StringBuilder sb = new StringBuilder(port.status()).append("\n\n스트림 PC:\n").append(port.pcs()).append("\n\n화질 설정 (moonlight_set):\n");
                    for (Map.Entry<String, String[]> e : port.settings().entrySet()) {
                        String v = e.getValue()[0];
                        sb.append(e.getKey()).append(" = ").append(v.isEmpty() ? "(기본)" : v).append(" — ").append(e.getValue()[1]).append('\n');
                    }
                    return Reply.ok(sb.toString().trim());
                }));
        cs.add(Command.of("moonlight_set", "문라이트 화질 바꾸기")
                .desc("문라이트 화질 설정 하나를 바꾼다 (해상도 res, fps, 비트레이트 bitrate, 코덱 codec 등 — 키와 넣을 수 있는 값은 moonlight_status). "
                        + "value 를 비우면 기본값으로. 다음 연결부터 적용된다.")
                .str("key", "설정 키 (moonlight_status 의 화질 설정)")
                .optStr("value", "새 값 (비우면 기본값)")
                .body(call -> {
                    String key = call.str("key"), value = call.str("value");
                    Map<String, String[]> all = port.settings();
                    if (!all.containsKey(key)) throw new Call.BadArgs("모르는 화질 설정: " + key + " — 있는 키: " + String.join(", ", all.keySet()));
                    String before = all.get(key)[0];
                    if (!port.set(key, value)) throw new Call.BadArgs(key + " 에 넣을 수 없는 값: " + value + " — " + all.get(key)[1]);
                    return Reply.ok("문라이트 " + key + ": " + (before.isEmpty() ? "(기본)" : before) + " → " + (value.isEmpty() ? "(기본)" : value) + " (다음 연결부터)");
                }));
        cs.add(Command.of("moonlight_address", "스트림 PC 주소")
                .desc("고른 스트림 PC 의 주소들을 보거나 바꾼다. action: list(지금 주소들) · add(다른 주소 더하기: 같은 PC 의 tailnet 주소 등) · "
                        + "remove(더한 주소 빼기) · set(처음 주소 바꾸기, 끊은 뒤에).")
                .choice("action", "할 일", true, "list", "add", "remove", "set")
                .optStr("address", "주소[:포트] (list 는 필요 없음)")
                .body(call -> {
                    String a = call.str("action"), addr = call.str("address");
                    if (!a.equals("list") && addr.isEmpty()) throw new Call.BadArgs("address 가 필요해요");
                    if (addr.contains(" ")) throw new Call.BadArgs("주소에 빈칸을 넣을 수 없어요");
                    switch (a) {
                        case "list": return Reply.ok(port.command("address"));
                        case "add": return Reply.ok(port.command("address add " + addr));
                        case "remove": return Reply.ok(port.command("address rm " + addr));
                        case "set": return Reply.ok(port.command("address " + addr));
                        default: throw new Call.BadArgs("모르는 action: " + a + " — list | add | remove | set");
                    }
                }));
        cs.add(Command.of("moonlight_pc_remove", "스트림 PC 지우기")
                .desc("페어링한 스트림 PC 를 Pocketop 의 목록에서 지운다 (PC 쪽 기기 목록은 PC 의 Apollo·Sunshine 웹 화면에서 지운다). 붙어 있던 PC 면 끊는다.")
                .str("pc", "PC 이름·주소·UUID (moonlight_status 의 목록)")
                .body(call -> {
                    String r = port.forget(call.str("pc"));
                    if (r == null) throw new Call.BadArgs("모르는 스트림 PC: " + call.str("pc") + "\n" + port.pcs());
                    return Reply.ok(r);
                }));
        cs.add(Command.of("moonlight_session_quit", "PC 세션 끝내기")
                .desc("고른 스트림 PC 에서 돌고 있는 스트림 세션(PC 의 앱)을 끝낸다. 스트림에 붙어 있으면 먼저 끊긴다.")
                .body(call -> Reply.ok(port.command("quit"))));
        cs.add(Command.of("moonlight_pair", "스트림 PC 페어링")
                .desc("스트림 PC(Apollo·Sunshine)와 페어링한다. Pocketop 이 PIN 을 만들어 이 도구의 진행 글과 폰 문라이트 페이지에 보인다: "
                        + "사용자가 PC 의 웹 화면(https://<PC>:47990 → PIN)에 그 PIN 을 넣을 때까지 5분 기다린다. 사용자에게 PIN 을 알려 준다.")
                .str("address", "스트림 PC 주소[:포트] (IP·이름)")
                .task()
                .body(call -> {
                    String addr = call.str("address");
                    if (addr.contains(" ")) throw new Call.BadArgs("주소에 빈칸을 넣을 수 없어요");
                    String pin = port.startPairing(addr);
                    String say = "PC 의 Apollo·Sunshine 웹 화면(https://" + addr.replaceAll(":\\d+$", "") + ":47990 → PIN)에 PIN " + pin + " 을 넣으세요. 5분 기다려요";
                    call.progress(say);
                    try {
                        while (port.pairing()) {
                            if (call.cancelled()) { port.command("disconnect"); return Reply.fail("페어링을 그만뒀어요"); }
                            Thread.sleep(500);
                        }
                    } finally { port.pairingOver(); }
                    String status = port.status();
                    return port.paired() ? Reply.ok(status) : Reply.fail("PIN 은 " + pin + " 이었어요. 결과: " + status);
                }));
    }
}
