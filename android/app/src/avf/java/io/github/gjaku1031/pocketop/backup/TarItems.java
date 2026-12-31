package io.github.gjaku1031.pocketop.backup;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 백업의 tar 를 항목 하나씩 읽는다. 이름은 바이트를 하나씩 글자로 옮긴 것(ISO-8859-1)이다: 우분투에는 UTF-8 이 아닌 이름이 있고,
 * {@code guest.TarReader} 는 그런 이름을 잃는다. 읽는 꼴은 우리 백업이 내는 것뿐이고, 모르는 종류는 거절한다 ({@link Backup#KNOWN_TYPES}).
 */
final class TarItems {
    /** 항목 하나. 내용은 {@link #read} 로 */
    static final class Item {
        final char type;
        final String name, link;
        final long size, mtime;
        final int mode;

        Item(char type, String name, String link, long size, long mtime, int mode) {
            this.type = type;
            this.name = name;
            this.link = link;
            this.size = size;
            this.mtime = mtime;
            this.mode = mode;
        }

        boolean isDir() { return type == '5' || type == '0' && name.endsWith("/"); }
        boolean isFile() { return type == '0' && !isDir(); }
        boolean isLink() { return type == '2'; }
        boolean isHardLink() { return type == '1'; }
    }

    private static final int MAX_NAME = 1 << 16;
    private final InputStream in;
    private final byte[] head = new byte[512], skipped = new byte[1 << 16];
    private long left, pad;

    /** @param in 압축과 암호를 푼 tar. 닫지 않는다 */
    TarItems(InputStream in) { this.in = in; }

    /** 다음 항목. 앞 항목의 읽지 않은 내용은 지나간다. 끝이면 null */
    Item next() throws IOException {
        byte[] b = skipped;
        for (int n; left > 0; ) if ((n = read(b, b.length)) < 0) break;
        Backup.skip(in, pad);
        pad = 0;
        String longName = null, longLink = null;
        while (Backup.readFully(in, head)) {
            if (empty(head)) return null;
            char type = head[156] == 0 || head[156] == '7' ? '0' : (char) (head[156] & 0xff);
            long size = Backup.parseNumber(head, 124, 12);
            if (size < 0 || size > Long.MAX_VALUE - 512) throw new ShownFailure(() -> Texts.get(R.string.backup_damaged_size));
            String name = longName != null ? longName : text(Backup.cbytes(head, 0, 100));
            if (!Backup.KNOWN_TYPES.contains(type)) throw new ShownFailure(() -> Texts.get(R.string.backup_unknown_entry, type, name));
            if (type == 'L' || type == 'K') {
                if (size > MAX_NAME) throw new ShownFailure(() -> Texts.get(R.string.backup_damaged_name));
                byte[] data = new byte[(int) (size + Backup.pad(size))];
                if (!Backup.readFully(in, data)) throw cut();
                String s = text(Backup.cbytes(data, 0, (int) size));
                if (type == 'L') longName = s; else longLink = s;
                continue;
            }
            left = size;
            pad = Backup.pad(size);
            return new Item(type, name, longLink != null ? longLink : text(Backup.cbytes(head, 157, 100)), size,
                    Math.max(0, Backup.parseNumber(head, 136, 12)), (int) Math.max(0, Backup.parseNumber(head, 100, 8)) & 07777);
        }
        return null;
    }

    /** 지금 항목의 내용. 다 읽었으면 -1 */
    int read(byte[] b, int len) throws IOException {
        if (left == 0) return -1;
        int n = in.read(b, 0, (int) Math.min(len, left));
        if (n < 0) throw cut();
        left -= n;
        return n;
    }

    /** 지금 항목의 내용을 통째로. 부른 쪽이 크기를 먼저 본다 */
    byte[] all(Item i) throws IOException {
        byte[] data = new byte[(int) i.size];
        if (data.length > 0 && !Backup.readFully(in, data)) throw cut();
        left = 0;
        return data;
    }

    private static boolean empty(byte[] h) {
        for (byte b : h) if (b != 0) return false;
        return true;
    }

    private static ShownFailure cut() { return new ShownFailure(() -> Texts.get(R.string.backup_cut)); }

    static String text(byte[] raw) { return new String(raw, StandardCharsets.ISO_8859_1); }
    static byte[] raw(String text) { return text.getBytes(StandardCharsets.ISO_8859_1); }

    /** 사람에게 보일 글: 바이트가 UTF-8 이면 그대로 읽고, 아닌 것은 물음표가 된다 */
    static String shown(String text) { return new String(raw(text), StandardCharsets.UTF_8); }
}
