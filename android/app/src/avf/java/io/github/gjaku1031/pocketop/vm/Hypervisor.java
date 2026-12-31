package io.github.gjaku1031.pocketop.vm;

import android.os.ParcelFileDescriptor;

import io.github.gjaku1031.pocketop.relay.RelayDialer;

import java.io.IOException;

/** 가상 머신을 만드는 쪽. 폰에서는 안드로이드의 AVF({@link AvfHypervisor}), 단위 시험에서는 가짜 */
interface Hypervisor {
    /**
     * 만들고 켠다. 게스트가 부팅을 마치기를 기다리지 않는다.
     *
     * @param spec   모양
     * @param events 이 가상 머신의 일을 들을 쪽. 돌려주기 전에도 불릴 수 있다
     * @return 켜진 가상 머신
     * @throws Left        쓸 수 없게 켜졌고, 끊었는데 멈춘 것을 보지 못함
     * @throws IOException 만들거나 켜지 못함. 도는 것은 없다. 디스크는 잠깐 더 열려 있을 수 있다
     */
    Machine start(VmSpec spec, Events events) throws IOException;

    /** 켜다 말았는데 아직 돌고 있을 수 있다 */
    final class Left extends IOException {
        final transient Machine machine;

        Left(Machine machine, Throwable cause) {
            super(cause);
            this.machine = machine;
        }
    }

    /** 켜진 가상 머신 하나 */
    interface Machine extends RelayDialer {
        /**
         * 게스트의 포트에 붙는다.
         *
         * @param port 게스트의 포트
         * @return 날 소켓. 받은 쪽이 닫는다
         * @throws IOException 꺼졌거나 듣는 쪽이 없음
         */
        ParcelFileDescriptor socket(int port) throws IOException;

        /**
         * 게스트와 나눠 쓰는 창.
         *
         * @return 창의 fd. 이 객체의 것이므로 받은 쪽이 닫지 않는다
         */
        ParcelFileDescriptor window();

        /**
         * 전원을 뽑듯 바로 끈다. 꺼지면 {@link Events#stopped} 가 온다. 이미 꺼졌으면 아무 일 없다. 다 꺼질 때까지 돌아오지 않을 수 있다. 답 없는
         * 게스트에 거는 부름이 있으면 그것이 끝날 때까지, 길어야 2초쯤 늦을 수 있다.
         */
        void kill();

        /** 꺼진 뒤 쥔 것을 놓는다 */
        void release();
    }

    /** 가상 머신이 알리는 것. 아무 스레드에서나 불린다 */
    interface Events {
        /**
         * 멈췄다. 한 번만.
         *
         * @param reason AOSP 의 {@code VirtualMachineCallback.STOP_REASON_*}
         */
        void stopped(int reason);

        /**
         * 콘솔에 찍힌 것.
         *
         * @param b   바이트. 돌려준 뒤에는 다시 쓰인다
         * @param len 길이
         */
        void console(byte[] b, int len);
    }
}
