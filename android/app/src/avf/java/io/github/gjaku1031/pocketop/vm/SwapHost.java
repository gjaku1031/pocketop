package io.github.gjaku1031.pocketop.vm;

import android.os.ParcelFileDescriptor;

import java.io.IOException;

/** 우분투의 스왑을 폰의 메모리에 담는 쪽 (vm/swap/README.md). 폰에서는 {@link PhoneSwap}, 단위 시험에서는 가짜 */
interface SwapHost {
    /**
     * 창 끝의 자리를 연다. 우분투와는 아직 말하지 않는다.
     *
     * @param window 공유 창. 여는 동안만 쓴다
     * @param at     창의 처음에서 자리까지 (바이트)
     * @param mb     스왑의 크기 (MB). 메모리는 우분투가 맡긴 만큼만 든다
     * @return 연 것
     * @throws IOException 이 폰에서는 안 됨
     */
    Held open(ParcelFileDescriptor window, long at, int mb) throws IOException;

    /** 담아 둔 것. {@link #serve} 말고는 아무 스레드에서나 부른다. 닫은 뒤에 불러도 된다 */
    interface Held extends AutoCloseable {
        /**
         * 우분투가 끊을 때까지 맡고 돌려준다. 스레드 하나를 통째로 쓴다.
         *
         * @param guest 게스트의 {@link SwapPlan#PORT} 에 이은 소켓
         * @return 스스로 그만둔 까닭 (로그용). 우분투가 끊었으면 null
         */
        String serve(ParcelFileDescriptor guest);

        /**
         * 메모리를 이만큼까지만 쓴다. 이미 담은 것은 버리지 않는다.
         *
         * @param mb 한도 (MB)
         */
        void limit(int mb);

        /**
         * 담은 것을 폰의 zram 으로 보낸다. 부르기 전에는 보내지 않는다.
         *
         * @param afterMs 담은 지 이만큼 지난 것부터 (ms). {@link SwapSender#OFF} 면 보내지 않는다
         */
        void send(int afterMs);

        /** @return 지금의 모습 */
        Look look();

        /** {@link #serve} 가 돌아온 뒤에 */
        @Override void close();
    }

    /**
     * 담는 쪽의 한때.
     *
     * @param mb     담은 것 (MB)
     * @param outMb  그 가운데 폰의 zram 에 나가 있는 것 (MB). 이 프로세스의 다른 것도 조금 든다
     * @param joined 우분투가 붙은 적이 있다: 그 뒤로 끊기면 우분투는 맡긴 것을 잃는다
     * @param full   한도에 닿아 더 받지 않는다
     */
    record Look(int mb, int outMb, boolean joined, boolean full) { }
}
