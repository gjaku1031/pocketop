package io.github.gjaku1031.pocketop.vm;

import android.content.Context;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/** 명령 {@code pocketop vm …} 이 가상 머신에 시키는 일. 글은 모두 부른 스레드의 언어다 */
public interface VmPort {
    /**
     * 이 폰의 것을 만든다. 부르기 전에는 {@code :vm} 프로세스를 띄우지 않는다.
     *
     * @param c 아무 Context
     * @return 가상 머신의 서비스에 묶어 일하는 것
     */
    static VmPort of(Context c) { return new VmDesk(() -> new VmClient(c), new VmLog(VmService.dir(c)), VmDesk.QUIT_MS, PhoneMemory::read); }

    /**
     * 지금의 상태.
     *
     * @return 여러 줄의 글
     * @throws IOException 가상 머신의 서비스가 답하지 않음
     */
    String status() throws IOException;

    /**
     * 켜고 우분투가 답할 때까지 기다린다. 이미 켜져 있으면 바로 돌아온다.
     *
     * @param memMb    메모리 (MB). 0 이면 정해진 크기
     * @param progress 바뀐 상태를 한 줄씩 들을 쪽
     * @return 켜진 뒤의 상태 글
     * @throws IOException 켜지 못함. 까닭은 {@code ShownFailure} 의 글
     */
    String start(int memMb, Consumer<String> progress) throws IOException;

    /**
     * 끄고 다 꺼질 때까지 기다린다. 이미 꺼져 있으면 바로 돌아온다.
     *
     * @param force    우분투에 묻지 않고 바로 끊을지
     * @param progress 바뀐 상태를 한 줄씩 들을 쪽
     * @return 꺼진 뒤의 상태 글
     * @throws IOException 끄지 못함
     */
    String stop(boolean force, Consumer<String> progress) throws IOException;

    /**
     * 폰의 램을 우분투의 스왑으로 쓸지 고른다. 다음에 켤 때부터 듣는다.
     *
     * @param choice {@code auto}, {@code on}, {@code off}. null 이면 그대로 둔다
     * @return 스왑의 지금 모습
     * @throws IOException 가상 머신의 서비스가 답하지 않거나 적지 못함
     */
    String swap(String choice) throws IOException;

    /**
     * 앱의 프로세스를 내리기 전에 끈다. {@link #stop} 과 같되 한도가 짧다: 우분투가 꺼지는 30초에 끊는 시간을 더해 40초. 이미 꺼져 있으면 바로 돌아온다.
     *
     * @return 꺼진 뒤의 상태 (로그)
     * @throws IOException 한도 안에 꺼진 것을 보지 못함. 켜져 있다는 표시가 남아, 다음에 갑자기 꺼졌다고 말한다
     */
    String powerOff() throws IOException;

    /**
     * 켜라는 말을 모두 거절하게 한다: 앱을 업데이트하는 동안 켜면 설치하는 순간 전원이 끊긴다. 켜져 있는 것을 끄지는 않는다.
     *
     * @return 닫으면 다시 켤 수 있다. 닫지 않고 이 프로세스가 죽어도 풀린다
     * @throws IOException 가상 머신의 서비스가 답하지 않음
     */
    Closeable hold() throws IOException;

    /**
     * 우분투를 깐다: 허락받은 디스크를 만들어 켜고, 안에서 스스로 까는 것을 다 될 때까지 듣는다. 깔던 것이면 이어진다.
     * 되면 켜 둔 채로, 안 되면 끈 뒤에 돌아온다: 껐다 켜야 남은 것부터 다시 한다.
     *
     * @param fresh 새로 만들 디스크. 사람이 이번 한 번에 허락한 것이고, 이 부름이 끝나거나 이 프로세스가 죽으면 허락도 없어진다
     * @param w     진행을 듣고 그만둘 때를 정하는 쪽
     * @throws IOException 안 됨. 까닭은 {@code ShownFailure} 의 글
     */
    void install(VmDisks.Fresh fresh, VmInstall.Watch w) throws IOException;

    /**
     * 콘솔 기록의 끝.
     *
     * @param previous 바로 앞에 켰던 것인지
     * @param lines    가장 많이 받을 줄 수
     * @return 줄들. 없으면 빈 목록
     * @throws IOException 읽지 못함
     */
    List<String> log(boolean previous, int lines) throws IOException;
}
