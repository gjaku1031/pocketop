package io.github.gjaku1031.pocketop.vm;

import android.os.ParcelFileDescriptor;

import java.io.IOException;

/** {@link SwapHost} 를 이 프로세스의 메모리로 한다. 네이티브는 {@code src/avf/cpp/swap_jni.c} 다 */
final class PhoneSwap implements SwapHost {
    @Override public Held open(ParcelFileDescriptor window, long at, int mb) throws IOException {
        long h;
        try {
            System.loadLibrary("pocketopswap");
            h = nativeOpen(window.getFd(), at, mb);
        } catch (UnsatisfiedLinkError e) {
            throw new IOException(e);
        }
        if (h < 0 && h > -4096) throw new IOException("mmap: errno " + -h);   // 주소는 맨 위 비트가 설 수 있다 (MTE 의 꼬리표)
        return new Memory(h);
    }

    private static final class Memory implements Held {
        /** 네이티브의 것. 닫았으면 0 */
        private long handle;

        Memory(long handle) { this.handle = handle; }

        @Override public String serve(ParcelFileDescriptor guest) {
            long h;
            synchronized (this) {
                h = handle;
            }
            return nativeServe(h, guest.getFd(), SwapPlan.SPIN_US, SwapPlan.FULL_WAIT_MS);   // 닫는 것은 이 스레드가 돌아온 뒤다
        }

        @Override public synchronized void limit(int mb) { if (handle != 0) nativeLimit(handle, mb); }

        @Override public synchronized void send(int afterMs) { if (handle != 0) nativeSend(handle, afterMs); }

        @Override public synchronized Look look() {
            int[] v = new int[4];
            if (handle != 0) nativeLook(handle, v);
            return new Look(v[0], v[3], v[1] != 0, v[2] != 0);
        }

        @Override public synchronized void close() {
            if (handle != 0) nativeClose(handle);
            handle = 0;
        }
    }

    private static native long nativeOpen(int window, long at, int mb);
    private static native String nativeServe(long handle, int guest, int spinUs, int fullWaitMs);
    private static native void nativeLimit(long handle, int mb);
    private static native void nativeSend(long handle, int afterMs);
    private static native void nativeLook(long handle, int[] out);
    private static native void nativeClose(long handle);
}
