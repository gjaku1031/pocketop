package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * 사람이 안드로이드의 파일 창에서 고른 꾸러미 (이 저장소 #171). 어느 앱이 내주는 것인지도, 끝이 있는지도 모르므로 크기를 세며 앱의 폴더에 베끼고,
 * 뒤의 일은 그 사본으로만 한다. 여기서 보는 것은 목록의 것에는 없는 두 가지다: 사람에게 말할 까닭(꾸러미가 아님, 너무 큼)과 공식 확장의 id.
 * 나머지 검사와 허용은 다른 확장과 같은 길이다 ({@link Extensions#installFile}).
 */
final class PickedFile {
    /** 압축 파일의 상한. 묶음의 상한({@link Bundle#MAX_BYTES})에 압축되지 않는 내용과 tar 의 머리말을 넉넉히 더한 것 */
    static final long MAX_PACKED = 2 * Bundle.MAX_BYTES;
    /** 풀어 읽는 양의 상한. 목록의 것과 달리 저장소의 다른 파일이 들어 있지 않다 */
    static final long MAX_UNPACKED = 4 * Bundle.MAX_BYTES;

    private PickedFile() { }

    /**
     * 베끼고, 깔 만한 것인지 본다. 아니면 사람에게 말할 까닭을 던진다.
     *
     * @param work     비어 있는 앱 폴더. 사본이 여기에 남는다
     * @param official 공식 목록이 쓰는 id 인가
     * @return 앱 폴더의 사본
     */
    static File take(Offer.Archive from, File work, ManifestReader reader, Predicate<String> official, BooleanSupplier stopped) throws IOException {
        File copy = new File(work, "picked.tar.gz"), look = new File(work, "picked");
        try (InputStream in = from.open(); OutputStream out = Files.newOutputStream(copy.toPath())) { copy(in, out, stopped); }
        Files.createDirectories(look.toPath());
        Bundle bundle;
        try (InputStream in = Files.newInputStream(copy.toPath())) {
            bundle = BundleArchive.unpack(in, "", look, stopped, MAX_UNPACKED);
        } catch (BundleArchive.Stopped e) {
            throw e;
        } catch (BadManifestException.TooBig e) {
            throw tooBig(e);
        } catch (IOException e) {
            if (FailureText.reason(e) == FailureText.Reason.SPACE) throw e;
            throw new ShownFailure(Texts.get(R.string.ext_file_broken), e);
        }
        String id = reader.head(StrictJson.parse(bundle.manifest())).id();
        // 점이 없는 id 는 공식 확장의 것이다 (규격 3.1): 목록을 아직 받지 못한 폰에서도, 앞으로 오를 것도 차지하지 못한다
        if (id.indexOf('.') < 0 || AppFeatures.Feature.of(id) != null || official.test(id)) throw new ShownFailure(Texts.get(R.string.ext_file_official, id));
        return copy;
    }

    /** 끝까지 베낀다. {@link #MAX_PACKED} 를 넘으면 그렇다고 던진다 */
    static void copy(InputStream in, OutputStream out, BooleanSupplier stopped) throws IOException {
        long left = MAX_PACKED;
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) >= 0; ) {
            if (stopped.getAsBoolean()) throw new BundleArchive.Stopped();
            if ((left -= n) < 0) throw tooBig(null);
            out.write(buf, 0, n);
        }
    }

    private static ShownFailure tooBig(Throwable e) { return new ShownFailure(Texts.get(R.string.ext_file_big, Bundle.MAX_BYTES >> 20, Bundle.MAX_FILES), e); }
}
