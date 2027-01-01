package io.github.gjaku1031.pocketop.vm;

import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;

/** 스왑을 담는 척한다. 우분투가 맡긴 양은 시험이 정한다 */
final class FakeSwap implements SwapHost {
    /** 이 폰에서는 열리지 않는다 */
    volatile boolean refuse;
    /** 우분투가 인사에 답하지 않는다 */
    volatile boolean silent;
    /** 이만큼 걸 때까지 답하지 않는다 */
    volatile int deafTimes;
    volatile int dialed;
    volatile int opened, closed, mb, limit = -1;
    /** 연 자리와 크기 */
    volatile long at;
    volatile int size;
    /** 우분투가 맡긴 것 */
    volatile int held, out;
    /** 담은 지 이만큼 지난 것을 폰의 zram 으로 보내라고 들었다. 듣지 않았으면 -1 */
    volatile int sendAfter = -1;
    private volatile boolean joined;
    private volatile String why;
    private volatile CountDownLatch end = new CountDownLatch(1);

    /** 이음이 끝난다. why: 스스로 그만둔 까닭, 우분투가 끊었으면 null */
    void end(String why) {
        this.why = why;
        end.countDown();
    }

    @Override public Held open(ParcelFileDescriptor window, long at, int mb) throws IOException {
        if (refuse) throw new IOException("mmap");
        this.at = at;
        size = mb;
        joined = false;
        why = null;
        end = new CountDownLatch(1);
        opened++;   // 끝에: 시험은 이것을 보고 end 를 부른다
        return new Held() {
            @Override public String serve(ParcelFileDescriptor guest) {
                if (++dialed <= deafTimes || silent) return "no hello";
                joined = true;
                try {
                    end.await();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return why;
            }

            @Override public void limit(int mb) { limit = mb; }
            @Override public void send(int afterMs) { sendAfter = afterMs; }
            @Override public Look look() { return new Look(held, out, joined, limit >= 0 && held >= limit); }
            @Override public void close() { closed++; }
        };
    }
}
