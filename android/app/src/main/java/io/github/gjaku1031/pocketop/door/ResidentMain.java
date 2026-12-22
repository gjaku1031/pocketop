package io.github.gjaku1031.pocketop.door;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;

/**
 * 상주 프로세스 쪽의 뼈대: 하나만 돌기, adb 에서 떨어져 나오기, 내리기. 상주 셋의 진입점({@code ConnectRaceMain}·{@code ShellInputMain}·{@code ShellWorkerMain})이
 * 함께 쓴다. 상주마다 다른 것(문을 여는 때, 우선순위, 상태 글)은 진입점에 남는다. 띄우는 쪽은 {@link ResidentShell}, 누가 물러나는지는 {@link Residents} 다.
 */
@NotShown("셸 프로세스의 로그와 상태 줄")
public final class ResidentMain {
    private final String tag, name, main;

    /**
     * 진입점 하나의 것을 만든다.
     *
     * @param tag  로그 태그
     * @param name 로그에 적을 상주의 이름 (예: "입력 상주")
     * @param main 진입점. 명령 줄에서 이 이름으로 상주를 찾는다
     */
    public ResidentMain(String tag, String name, Class<?> main) {
        this.tag = tag;
        this.name = name;
        this.main = main.getName();
    }

    /**
     * 하나만 돌게 한다: 인자가 다른 옛 상주는 내리고, 같은 것이 이미 떠 있으면 물러나라고 한다. 제 키·포트·기록 파일은 이것이 참을 준 뒤에 쓴다:
     * 떠 있는 쌍둥이의 것을 덮지 않게.
     *
     * @param args 진입점이 받은 인자 (제 명령 줄을 읽지 못할 때만 쓴다)
     * @return 내가 돈다. 거짓이면 그대로 끝낸다
     */
    public boolean takeOver(String[] args) {
        int me = android.os.Process.myPid();
        // 내 인자는 /proc 에서 다시 읽는다: 남의 것과 같은 잣대로 견준다
        Residents.Proc self = Residents.read(me, main);
        if (self == null) self = new Residents.Proc(me, Long.MAX_VALUE, List.of(args));
        Residents.Plan plan = Residents.plan(self, others());
        for (int pid : plan.kill()) Log.i(tag, "인자가 다른 옛 " + name + " pid " + pid + " 를 내림: " + kill(pid));
        if (plan.quit()) Log.i(tag, name + " pid " + plan.twin() + " 가 이미 떠 있어 물러남");
        return !plan.quit();
    }

    /**
     * adb 연결이 끊겨도 남게 제 세션으로 떨어져 나온다 (셸이 {@code &} 로 띄운 자식이라 그룹 머리가 아니다). 안 되면 그대로 돈다.
     *
     * @return 시작 줄에 적을 글
     */
    public String detach() {
        try {
            Os.setsid();
            return "세션 분리";
        } catch (ErrnoException e) {
            Log.w(tag, "setsid 실패", e);
            return "세션 분리 못 함";
        }
    }

    /**
     * 지금 도는 이 종류의 상주들 (나는 뺀다).
     *
     * @return 없으면 빈 목록
     */
    public List<Residents.Proc> others() { return Residents.running(android.os.Process.myPid(), main, ResidentShell.RUN); }

    /**
     * 도는 상주를 모두 내린다.
     *
     * @return 하나마다 {@code pid 4321 내림} 꼴의 글. 도는 것이 없었으면 빈 목록
     */
    public List<String> stopAll() {
        List<String> done = new ArrayList<>();
        for (Residents.Proc p : others()) done.add("pid " + p.pid() + " " + kill(p.pid()));
        return done;
    }

    private String kill(int pid) {
        try {
            Os.kill(pid, OsConstants.SIGKILL);
            return "내림";
        } catch (ErrnoException e) {
            Log.w(tag, "pid " + pid + " 를 내리지 못함", e);
            return "내리지 못함";
        }
    }

    /**
     * 진입점이 예외로 끝난다: 소리 없이 사라지지 않게 로그와 기록 파일에 남긴다.
     *
     * @param cmd    하던 명령
     * @param t      끝난 까닭. 기록에는 종류만 적는다 (글에 개인 값이 들 수 있다)
     * @param record 이번 실행의 기록, 아직 없으면 null
     */
    public void died(String cmd, Throwable t, ResidentLog record) {
        Log.e(tag, cmd + " 가 예외로 끝남", t);
        if (record == null) return;
        record.add("예외로 끝남: " + t.getClass().getName());
        record.flush();
    }
}
