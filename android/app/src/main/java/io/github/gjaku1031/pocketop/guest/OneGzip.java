package io.github.gjaku1031.pocketop.guest;

import java.io.IOException;
import java.io.InputStream;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;

/**
 * 조각 하나짜리 gzip 만 읽는다. 자바의 것은 조각이 끝나면 제 read 를 다시 불러 다음 조각으로 넘어간다: 빈 조각을 이어 붙인 작은 파일이
 * 푼 양은 0 인 채로 스택을 넘치게 한다 (StackOverflowError 는 아무도 잡지 않아 앱이 꺼진다). 확장을 묶는 도구들도, 우리 백업도 조각 하나로 낸다
 */
public final class OneGzip extends GZIPInputStream {
    private final Supplier<IOException> many;
    private boolean reading;

    /**
     * gzip 머리를 읽고 연다.
     *
     * @param in   gzip 흐름
     * @param size 읽기 버퍼 크기 (바이트)
     * @param many 조각이 둘 이상이면 던질 것
     * @throws IOException gzip 머리가 틀렸거나 읽지 못했다
     */
    public OneGzip(InputStream in, int size, Supplier<IOException> many) throws IOException {
        super(in, size);
        this.many = many;
    }

    @Override public int read(byte[] b, int off, int len) throws IOException {
        if (reading) throw many.get();
        reading = true;
        try { return super.read(b, off, len); } finally { reading = false; }
    }
}
