package io.github.gjaku1031.pocketop.ninep;

import java.io.IOException;

/** 우분투의 프로그램이 받을 리눅스 오류 하나. 번호는 아키텍처와 상관없이 같은 것들이다 */
public final class NineError extends IOException {
    /** 없음 */
    public static final int ENOENT = 2;
    /** 입출력 실패 */
    public static final int EIO = 5;
    /** 연 적이 없거나 닫은 것 */
    public static final int EBADF = 9;
    /** 메모리가 모자람 */
    public static final int ENOMEM = 12;
    /** 허락하지 않음 */
    public static final int EACCES = 13;
    /** 폴더가 아님 */
    public static final int ENOTDIR = 20;
    /** 폴더임 */
    public static final int EISDIR = 21;
    /** 틀린 요청 */
    public static final int EINVAL = 22;
    /** 연 것이 너무 많음 */
    public static final int EMFILE = 24;
    /** 읽기만 됨 */
    public static final int EROFS = 30;
    /** 이름이 너무 긺 */
    public static final int ENAMETOOLONG = 36;
    /** 이름이 UTF-8 이 아님 */
    public static final int EILSEQ = 84;
    /** 하지 않는 일 */
    public static final int EOPNOTSUPP = 95;

    /** 리눅스의 오류 번호 */
    public final int errno;

    /**
     * 오류를 만든다.
     *
     * @param errno 리눅스의 오류 번호
     */
    public NineError(int errno) {
        super("errno " + errno);
        this.errno = errno;
    }

    /** 요청마다 던질 수 있는 답이라 스택을 모으지 않는다 */
    @Override public synchronized Throwable fillInStackTrace() { return this; }
}
