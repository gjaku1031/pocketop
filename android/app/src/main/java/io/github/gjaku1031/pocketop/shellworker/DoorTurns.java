package io.github.gjaku1031.pocketop.shellworker;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;

/**
 * 일꾼 상주의 문이 연결을 받는 차례. 하나씩 받는다(메모리 정리와 SF 덤프가 겹치지 않게). 모니터 문제의 기록({@link WorkerVerb#DISPLAY_LOG})만 차례를 비켜 준다:
 * 길면 6초라, 그 사이 모니터를 뽑으면 화면 풀기가 그만큼 늦는다. 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
final class DoorTurns {
    /** 연결 하나를 끝까지 맡는 쪽 */
    interface Handler {
        /**
         * 연결 하나 (제 스레드에서). 던지지 않는다.
         *
         * @param s    받은 연결. 닫는 것은 {@link DoorTurns} 가 한다
         * @param pass 부르면 이 일이 끝나기 전에 다음 연결을 받는다
         */
        void handle(Socket s, Runnable pass);
    }

    /** 받기에 실패한 뒤 쉬는 시간: 잇달아 실패해도 바쁘게 돌지 않게 */
    private static final long RETRY_NS = 100_000_000;

    private DoorTurns() { }

    /**
     * 끝내라고 할 때까지 연결을 받는다.
     *
     * @param door    문
     * @param quit    끝낼지 (앞 연결이 끝난 뒤에 묻는다)
     * @param handler 연결을 맡는 쪽
     * @throws IOException 문이 닫혔다
     */
    static void run(ServerSocket door, BooleanSupplier quit, Handler handler) throws IOException {
        Semaphore turn = new Semaphore(1);
        while (true) {
            turn.acquireUninterruptibly();
            if (quit.getAsBoolean()) return;
            Socket s;
            try {
                s = door.accept();
            } catch (IOException e) {
                if (door.isClosed()) throw e;
                // 이 연결만 버린다: 상주가 같이 죽지 않게
                java.util.concurrent.locks.LockSupport.parkNanos(RETRY_NS);
                turn.release();
                continue;
            }
            java.util.concurrent.atomic.AtomicBoolean passed = new java.util.concurrent.atomic.AtomicBoolean();
            Runnable pass = () -> { if (passed.compareAndSet(false, true)) turn.release(); };
            Thread t = new Thread(() -> {
                try (Socket mine = s) {
                    handler.handle(mine, pass);
                } catch (IOException e) {
                    // 닫다가 난 것: 이미 답한 연결이다
                } finally {
                    pass.run();
                }
            }, "pocketop-worker-door");
            t.setDaemon(true);
            t.start();
        }
    }

    /**
     * 오래 걸려도 되는 일은 시작할 때 차례를 넘기고 한다.
     *
     * @param jobs 일을 하는 쪽
     * @param pass {@link Handler#handle} 이 받은 것
     * @return 같은 일을 하는 쪽
     */
    static WorkerDoor.Jobs passing(WorkerDoor.Jobs jobs, Runnable pass) {
        return r -> {
            if (r.verb() == WorkerVerb.DISPLAY_LOG) pass.run();
            return jobs.run(r);
        };
    }
}
