package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 깔려 있는 확장이 선언한 것 (규격 3장): 타일·위젯·테마처럼 앱이 그리는 것은 모두 여기서 읽는다. 읽은 목록을 쥐고 있어 {@link #now} 는 아무 스레드에서나 바로 답한다.
 * <p>
 * 설치 폴더의 manifest 는 깔린 뒤에 게스트의 프로그램이 고칠 수 있다. 그래서 깔 때와 같은 검사를 다시 지나고 기록과 id·판이 같은 것만 낸다.
 * 그 안에서 명령을 바꿔 치는 것까지는 막지 못한다: 같은 계정의 프로그램이 이미 무엇이든 돌릴 수 있다 (규격 8장).
 * 폰의 것은 {@link Port} 뒤에 있어 안드로이드 없이 돈다 (단위 시험).
 */
public final class Declared {
    /** 폰의 것. {@link #refresh} 를 부른 스레드에서 부른다 */
    interface Port {
        /** 깔린 확장 모두 ({@link PhoneRecords#with}) */
        Map<String, Records.Entry> records();
        /** 폰의 장부와 남겨 둔 묶음 */
        PhoneRecords phone();
        Fit.Ubuntu ubuntu();
        /** 게스트 최상단의 폰 쪽 자리 */
        File guestRoot();
        /** 스키마 파일의 내용 */
        byte[] schema() throws IOException;
    }

    /**
     * 확장 하나.
     *
     * @param rests   깔린 뒤에 조건이 사라져 쉰다 (규격 3.2)
     * @param allowed 깔 때 허락받은 묶음이 청한, 공식 확장만 켜는 앱 기능. 기록과 장부와 묶음이 어긋나면 비어 있다 ({@link PhoneRecords#agree}).
     *                묶음의 해시를 내는 일이라 목록을 읽을 때 한 번 정해 두고, 볼 때는 이것만 본다
     */
    record Item(Records.Entry entry, Manifest manifest, boolean rests, Set<String> allowed) {
        String id() { return entry.id(); }
        /** 기기 언어의 이름 (화면에 보일 글). 언어가 바뀌면 달라진다 */
        String name() { return UntrustedText.name(Manifest.localized(manifest.json().get("name"), Texts.locale().getLanguage()), id()); }
    }

    private final Port port;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private volatile List<Item> now = List.of();

    Declared(Port port) { this.port = port; }

    File guestRoot() { return port.guestRoot(); }
    /** 모니터 바탕화면이 있는 우분투다 */
    boolean desktop() { return port.ubuntu() == Fit.Ubuntu.DESKTOP; }

    /** 마지막으로 읽은 것, id 의 차례 */
    List<Item> now() { return now; }

    /**
     * 그 확장을 지웠거나 지우는 중인가. {@link #now} 는 그 일이 끝나야 달라지므로 기록을 바로 읽는다 (메인 스레드에서 부르지 않는다).
     * 엔진은 지운다고 먼저 적고 설정과 데이터는 맨 나중에 지운다 (ext_engine.py 의 remove_one): 아니라고 답한 바로 뒤에 쓴 것은 함께 지워진다
     */
    boolean gone(String id) {
        Records.Entry e = port.records().get(id);
        return e == null || e.removing();
    }

    /** 목록이 달라지면 부른다. 읽은 스레드에서 부르므로 화면의 일은 메인으로 넘긴다 */
    public void addObserver(Runnable r) { observers.add(r); }
    public void removeObserver(Runnable r) { observers.remove(r); }

    /**
     * 다시 읽는다. 파일을 읽으니 메인 스레드에서 부르지 않는다. 부르는 곳은 {@link Services} 하나다: 확장을 깔거나 올리는 도중이 아니라
     * 끝난 뒤에 부른다. 도중의 목록에는 잠깐 빠진 것이 있어 타일과 위젯이 사라졌다 돌아온다
     */
    public synchronized void refresh() {
        List<Item> read = read(port);
        if (read.equals(now)) return;
        now = List.copyOf(read);
        for (Runnable r : observers) r.run();
    }

    /** 지금 깔려 있는 것을 바로 읽는다 */
    static List<Item> read(Port port) {
        List<Item> read = new ArrayList<>();
        ManifestReader reader = null;
        Fit.Ubuntu ubuntu = port.ubuntu();
        for (Records.Entry e : port.records().values()) {
            File folder = e.folder(port.guestRoot());
            if (!e.installed() || !folder.isDirectory()) continue;   // 우분투를 다시 깔면 기록만 남는다 (규격 5.4)
            try {
                if (reader == null) reader = new ManifestReader(port.schema());
                Manifest m = reader.full(StrictJson.parse(Files.readAllBytes(new File(folder, Bundle.MANIFEST).toPath())));
                if (!m.id().equals(e.id()) || !m.version().equals(e.version())) throw new BadManifestException("identity", m.id() + " " + m.version());
                String old = OldNamesInBundle.find(folder.toPath(), e.digest());
                if (old != null) {
                    Log.w(Extensions.TAG, "깔린 " + e.id() + " " + e.version() + " 은 앱 0.5.4 전의 이름을 써서 업데이트할 때까지 그 타일·위젯·테마를 뺌: " + old);
                    continue;
                }
                read.add(new Item(e, m, e.ubuntu().equals("desktop") && ubuntu != Fit.Ubuntu.DESKTOP, allowed(port, reader, e, m)));
            } catch (IOException bad) {
                Log.w(Extensions.TAG, "깔린 " + e.id() + " 의 manifest 를 쓸 수 없어 그 타일·위젯·테마를 뺌", bad);
            }
        }
        return read;
    }

    /** 대부분의 확장은 청하지 않는다: 그때는 장부도 묶음도 읽지 않는다 */
    private static Set<String> allowed(Port port, ManifestReader reader, Records.Entry e, Manifest m) {
        if (AppFeatures.official(m).isEmpty()) return Set.of();
        PhoneRecords phone = port.phone();
        PhoneRecords.Entry kept = phone.read().get(e.id());
        if (!PhoneRecords.agree(e, kept)) {
            Log.w(Extensions.TAG, e.id() + " 의 기록이 폰의 장부와 달라 공식 확장만 켜는 기능을 막음");
            return Set.of();
        }
        try {
            return AppFeatures.official(phone.allowed(kept, reader));
        } catch (IOException bad) {
            Log.w(Extensions.TAG, e.id() + " 의 남겨 둔 묶음을 읽지 못해 공식 확장만 켜는 기능을 막음", bad);
            return Set.of();
        }
    }
}
