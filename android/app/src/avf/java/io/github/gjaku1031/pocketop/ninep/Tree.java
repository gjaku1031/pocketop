package io.github.gjaku1031.pocketop.ninep;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;

/**
 * 9P 로 내는 폴더 하나. 여러 스레드가 겹쳐 부른다. 안 되면 {@link NineError} 를 던지고, 다른 예외는 우분투에 입출력 실패로 간다.
 * 이름은 {@link NineServer} 가 이미 살폈다: 비어 있지 않고 {@code .}·{@code ..} 이 아니며 {@code /} 와 0 이 없고 UTF-8 로 255바이트 안이다.
 */
public interface Tree {
    /**
     * 맨 위 폴더.
     *
     * @return 새로 연 자리. 부른 쪽이 닫는다
     * @throws IOException 열 수 없다
     */
    Node root() throws IOException;

    /**
     * 남은 자리.
     *
     * @return 지금
     * @throws IOException 알 수 없다
     */
    Space space() throws IOException;

    /** 자리에 있는 것의 종류 */
    enum Kind {
        /** 폴더 */ DIR, /** 보통 파일 */ FILE, /** 링크 */ LINK, /** 열어 주지 않는 것: 파이프, 소켓, 장치 */ OTHER
    }

    /**
     * 파일의 모습. 주인과 권한은 없다: 폰의 저장소에는 그것이 없어 서버가 하나로 답한다.
     *
     * @param kind   종류
     * @param id     파일마다 다른 번호 (inode)
     * @param links  이름의 수
     * @param size   크기 (바이트)
     * @param blocks 차지한 자리 (512바이트씩)
     * @param atime  읽은 때
     * @param mtime  고친 때
     * @param ctime  모습이 바뀐 때
     */
    record Attr(Kind kind, long id, long links, long size, long blocks, Time atime, Time mtime, Time ctime) { }

    /**
     * 때.
     *
     * @param sec  1970년부터의 초
     * @param nsec 나노초
     */
    record Time(long sec, long nsec) { }

    /**
     * 저장소의 크기.
     *
     * @param block  한 칸 (바이트)
     * @param blocks 전체 칸
     * @param free   빈 칸
     * @param usable 쓸 수 있는 칸
     */
    record Space(long block, long blocks, long free, long usable) { }

    /**
     * 만들어 연 파일.
     *
     * @param node 그 자리
     * @param open 연 것
     */
    record Made(Node node, Open open) { }

    /** 붙잡은 자리 하나. 이름이 바뀌거나 옮겨져도 같은 것을 가리킨다 */
    interface Node extends Closeable {
        /** @return 종류. 바뀌지 않는다 */
        Kind kind();

        /**
         * 지금의 모습.
         *
         * @return 모습
         * @throws IOException 읽을 수 없다
         */
        Attr attr() throws IOException;

        /**
         * 같은 자리를 하나 더 붙잡는다.
         *
         * @return 따로 닫는 것
         * @throws IOException 더 붙잡을 수 없다
         */
        Node copy() throws IOException;

        /**
         * 이 폴더 안의 것을 붙잡는다. 링크를 따라가지 않는다.
         *
         * @param name 이름 하나
         * @return 새로 연 자리
         * @throws IOException 없거나 허락하지 않는다
         */
        Node child(String name) throws IOException;

        /**
         * 붙잡지 않고 모습만 본다. 링크를 따라가지 않는다.
         *
         * @param name 이름 하나
         * @return 모습, 그 사이 없어졌으면 null
         * @throws IOException 있는지 없는지 볼 수 없다. null 로 답하면 폴더에서 지워진 것으로 안다
         */
        Attr look(String name) throws IOException;

        /**
         * 이 폴더를 읽을 수 있는지 본다. 열 때 부른다: 읽다가 난 오류는 넘겨 버리고 빈 폴더로 보이는 프로그램이 있다.
         *
         * @throws IOException 읽을 수 없다
         */
        void enter() throws IOException;

        /**
         * 이 폴더 안의 이름들. {@code .} 과 {@code ..} 은 뺀다.
         *
         * @param most 이보다 많으면 던진다
         * @return 이름들
         * @throws IOException 읽을 수 없거나 너무 많다
         */
        List<String> names(int most) throws IOException;

        /**
         * 이 파일을 연다.
         *
         * @param read     읽을지
         * @param write    쓸지
         * @param truncate 비울지
         * @return 연 것
         * @throws IOException 열 수 없다
         */
        Open open(boolean read, boolean write, boolean truncate) throws IOException;

        /**
         * 이 폴더 안에 파일을 만들어 연다.
         *
         * @param name      이름
         * @param read      읽을지
         * @param write     쓸지
         * @param truncate  이미 있으면 비울지
         * @param exclusive 이미 있으면 던질지
         * @return 만든 것
         * @throws IOException 만들 수 없다
         */
        Made create(String name, boolean read, boolean write, boolean truncate, boolean exclusive) throws IOException;

        /**
         * 이 폴더 안에 폴더를 만든다.
         *
         * @param name 이름
         * @throws IOException 만들 수 없다
         */
        void mkdir(String name) throws IOException;

        /**
         * 이 폴더 안의 것을 지운다.
         *
         * @param name 이름
         * @param dir  폴더를 지우는지. 있는 것과 다르면 던진다
         * @throws IOException 지울 수 없다
         */
        void remove(String name, boolean dir) throws IOException;

        /**
         * 이 폴더 안의 것을 옮긴다. 가는 곳에 파일이 있으면 한 번에 바꿔 놓는다.
         *
         * @param name 지금 이름
         * @param to   갈 폴더. 이 나무의 것
         * @param then 새 이름
         * @throws IOException 옮길 수 없다
         */
        void rename(String name, Node to, String then) throws IOException;

        /**
         * 이 파일의 크기를 바꾼다.
         *
         * @param size 새 크기 (바이트)
         * @throws IOException 바꿀 수 없다
         */
        void resize(long size) throws IOException;

        /**
         * 때를 적는다.
         *
         * @param atime 읽은 때. 두려면 null
         * @param mtime 고친 때. 두려면 null
         * @throws IOException 적을 수 없다
         */
        void touch(Time atime, Time mtime) throws IOException;

        /**
         * 링크가 가리키는 글.
         *
         * @return 적힌 그대로
         * @throws IOException 링크가 아니다
         */
        String target() throws IOException;

        /**
         * 이 폴더의 이름들을 저장 장치에 적는다.
         *
         * @throws IOException 적지 못했다
         */
        void sync() throws IOException;
    }

    /** 연 파일 하나 */
    interface Open extends Closeable {
        /**
         * 읽는다.
         *
         * @param b   담을 곳
         * @param off 담을 자리
         * @param len 바랄 바이트
         * @param at  파일의 자리
         * @return 읽은 바이트. 끝이면 0. 끝이 아니면 모자라지 않는다
         * @throws IOException 읽지 못했다
         */
        int read(byte[] b, int off, int len, long at) throws IOException;

        /**
         * 쓴다.
         *
         * @param b   쓸 것
         * @param off 쓸 것의 자리
         * @param len 바이트
         * @param at  파일의 자리
         * @return 쓴 바이트. 모자라면 까닭은 다음 번에 던진다. <b>여기 든 것은 저장소가 받은 것이다</b>: 닫을 때에야 나오는 오류는 우분투의 프로그램에 닿지 않는다
         * @throws IOException 한 바이트도 쓰지 못했다
         */
        int write(byte[] b, int off, int len, long at) throws IOException;

        /** @return 지금의 모습 @throws IOException 읽을 수 없다 */
        Attr attr() throws IOException;

        /**
         * 크기를 바꾼다.
         *
         * @param size 새 크기 (바이트)
         * @throws IOException 바꿀 수 없다
         */
        void resize(long size) throws IOException;

        /**
         * 저장 장치에 적는다.
         *
         * @param dataOnly 내용과 크기만
         * @throws IOException 적지 못했다
         */
        void sync(boolean dataOnly) throws IOException;
    }
}
