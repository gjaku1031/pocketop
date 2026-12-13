package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 소켓에 붙은 게스트 프로그램을 어느 확장이 띄웠는지 (ADR-0048). 스스로 밝힌 이름 대신, 커널이 알려 준 pid 에서 부모를 따라 올라가며
 * 프로세스가 시작할 때의 환경({@code /proc/<pid>/environ})에 있는 {@value #VARIABLE} 를 읽는다. 환경은 확장을 띄우는 쪽(엔진, 내놓은 명령)이 준다.
 * <p>
 * 모르고 부르는 확장을 가려낼 뿐 경계가 아니다: 환경에서 이 이름을 지우고 exec 하면 같은 pid 에서도 사라지고, 사람의 셸이나 앱이 바로 띄운 것이면 조상에도 없다.
 * 제 환경을 못 읽게 할 수도 있고(dumpable 끄기), 같은 uid 라 남의 프로세스 안에서 돌 수도 있다. 부모에게서 떨어져 나가기만 한 것은 환경이 남아 가려낸다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class GuestCaller {
    static final String VARIABLE = "POCKETOP_EXT_ID";
    /** 부모를 따라가는 한도. 앱에서 게스트 셸까지 스무 걸음이 안 된다. 따라가는 사이 pid 가 다시 쓰여 고리가 되어도 끝나게 */
    private static final int DEPTH = 128;

    private GuestCaller() { }

    /**
     * 가까운 조상(자신 포함)부터, 겹치는 것은 하나로. 확장이 띄운 것이 아니면 비어 있다.
     *
     * @param self 앱의 pid: 여기서 멈춘다
     * @throws IOException 붙은 프로그램의 환경을 읽지 못했다: 누구인지 모른다
     */
    public static List<String> extensions(File proc, int pid, int self) throws IOException {
        Set<String> found = new LinkedHashSet<>();
        int at = pid;
        for (int n = 0; n < DEPTH && at > 1 && at != self; n++) {
            File dir = new File(proc, String.valueOf(at));
            try {
                String id = variable(Files.readAllBytes(new File(dir, "environ").toPath()));
                if (id != null) found.add(id);
                at = parent(new String(Files.readAllBytes(new File(dir, "status").toPath()), StandardCharsets.UTF_8));
            } catch (IOException e) {
                if (at == pid) throw e;
                break;   // 조상이 그 사이 끝났거나 앱의 것이 아니다 (zygote)
            }
        }
        return new ArrayList<>(found);
    }

    /** 이름이 두 번 있으면 앞의 것: 셸과 파이썬이 읽는 것과 같다 */
    private static String variable(byte[] environ) {
        for (String kv : new String(environ, StandardCharsets.UTF_8).split("\0"))
            if (kv.startsWith(VARIABLE + "=")) return kv.length() > VARIABLE.length() + 1 ? kv.substring(VARIABLE.length() + 1) : null;
        return null;
    }

    private static int parent(String status) throws IOException {
        for (String line : status.split("\n"))
            if (line.startsWith("PPid:")) return Integer.parseInt(line.substring(5).trim());
        throw new IOException("PPid 가 없음");
    }
}
