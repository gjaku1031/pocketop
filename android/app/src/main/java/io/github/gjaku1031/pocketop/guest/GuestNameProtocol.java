package io.github.gjaku1031.pocketop.guest;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 게스트 훅이 이름을 물을 때 쓰는 glibc nscd 프로토콜 v2 의 답 ({@link GuestNames}). 안드로이드 API 를 쓰지 않는다 (JVM 시험).
 * <p>
 * DroidDeck 의 {@code runtime/GuestNameService.kt} 의 {@code GuestNameProtocol} 과 hosts 읽기 (main {@code 4e33cc20e}, #4013, GPL-3.0)를
 * Java 로 옮긴 것이다. 다른 점: hosts 의 주소는 {@code Os.inet_pton} 대신 글자로 먼저 거른 뒤 {@link InetAddress} 로 읽는다.
 */
final class GuestNameProtocol {
    private GuestNameProtocol() { }

    private static final int VERSION = 2;
    private static final int HOST4 = 4;
    private static final int HOST6 = 5;
    private static final int ADDRINFO = 14;
    private static final int AF_INET = 2;
    private static final int AF_INET6 = 10;
    private static final int HOST_NOT_FOUND = 1;
    private static final int TRY_AGAIN = 2;
    static final int MAX_ADDRESSES = 32;

    /** 주소 하나를 찾는다. null 은 잠깐의 실패(다시 물으면 될 수 있다), 빈 목록은 그런 이름이 없다는 확실한 답 */
    interface Lookup { List<byte[]> find(String name, int addressSize) throws IOException; }

    /**
     * 답에 넣을 주소: 32개까지, 크기가 정해졌으면(4 또는 16) 그 크기만. 둘 다 섞여 있으면 마지막 칸을 비워 두지 않고
     * 다른 갈래의 첫 주소를 넣는다 (IPv4 만 32개 넘게 와도 IPv6 하나는 남게)
     */
    static List<byte[]> addressesForReply(Iterable<byte[]> addresses, int addressSize) {
        List<byte[]> selected = new ArrayList<>(MAX_ADDRESSES);
        int families = 0;
        for (byte[] address : addresses) {
            int family;
            if (address.length == 4) family = 1;
            else if (address.length == 16) family = 2;
            else continue;
            if (addressSize != 0 && address.length != addressSize) continue;
            if (selected.size() == MAX_ADDRESSES) {
                if ((families & family) != 0) continue;
                selected.set(MAX_ADDRESSES - 1, address);
                break;
            }
            selected.add(address);
            families |= family;
            if (selected.size() == MAX_ADDRESSES && (addressSize != 0 || families == 3)) break;
        }
        return selected;
    }

    /** 물음 하나를 읽고 답을 만든다. 모르는 물음이면 null (연결을 그냥 닫는다) */
    static byte[] respond(DataInputStream input, Lookup lookup) throws IOException {
        byte[] head = new byte[12];
        input.readFully(head);
        ByteBuffer header = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        int version = header.getInt(), type = header.getInt(), size = header.getInt();
        if (version != VERSION || (type != HOST4 && type != HOST6 && type != ADDRINFO) || size < 2 || size > 1024) return null;
        byte[] key = new byte[size];
        input.readFully(key);
        boolean valid = key[size - 1] == 0;
        for (int i = 0; valid && i < size - 1; i++) valid = key[i] < 0 || (key[i] > 32 && key[i] != 127);
        int expectedSize = type == HOST4 ? 4 : type == HOST6 ? 16 : 0;
        List<byte[]> resolved = valid ? lookup.find(new String(key, 0, size - 1, StandardCharsets.UTF_8), expectedSize) : new ArrayList<>();
        List<byte[]> addresses = addressesForReply(resolved == null ? new ArrayList<>() : resolved, expectedSize);
        int found = addresses.isEmpty() ? 0 : 1;
        int bytes = 0;
        for (byte[] a : addresses) bytes += a.length;
        int error = resolved == null ? TRY_AGAIN : found == 0 ? HOST_NOT_FOUND : 0;
        if (type == ADDRINFO) {
            ByteBuffer out = ByteBuffer.allocate(24 + bytes + addresses.size()).order(ByteOrder.LITTLE_ENDIAN);
            out.putInt(VERSION).putInt(found).putInt(addresses.size()).putInt(bytes).putInt(0).putInt(error);
            for (byte[] a : addresses) out.put(a);
            for (byte[] a : addresses) out.put((byte) (a.length == 4 ? AF_INET : AF_INET6));
            return out.array();
        }
        ByteBuffer out = ByteBuffer.allocate(32 + found * key.length + bytes).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(VERSION).putInt(found).putInt(found * key.length).putInt(0)
                .putInt(type == HOST4 ? AF_INET : AF_INET6).putInt(expectedSize).putInt(addresses.size()).putInt(error);
        if (found == 1) out.put(key);
        for (byte[] a : addresses) out.put(a);
        return out.array();
    }

    private static final Pattern ADDRESS = Pattern.compile("[0-9A-Fa-f:.]+");

    /** 게스트 /etc/hosts 의 줄에서 그 이름의 주소. 줄에 이름이 없으면 null (안드로이드에 묻는다) */
    static List<byte[]> localAddresses(Iterable<String> lines, String name, int addressSize) {
        String wanted = name;
        while (wanted.endsWith(".")) wanted = wanted.substring(0, wanted.length() - 1);
        wanted = wanted.toLowerCase(Locale.ROOT);
        List<byte[]> found = new ArrayList<>();
        boolean named = false;
        for (String line : lines) {
            int hash = line.indexOf('#');
            String[] words = (hash < 0 ? line : line.substring(0, hash)).trim().split("\\s+");
            if (words.length < 2 || !ADDRESS.matcher(words[0]).matches()) continue;
            boolean has = false;
            for (int i = 1; i < words.length && !has; i++) has = words[i].toLowerCase(Locale.ROOT).equals(wanted);
            if (!has) continue;
            try {
                // 숫자로 된 주소만 넘기므로 DNS 를 묻지 않는다
                found.add(InetAddress.getByName(words[0]).getAddress());
                named = true;
            } catch (UnknownHostException ignored) {
                // 주소 꼴이 아닌 줄 (예: 1.2.3)
            }
        }
        return named ? addressesForReply(found, addressSize) : null;
    }

    /**
     * 안드로이드가 "그런 이름은 없다" 고 확실히 답했나. 아니면(망이 없음, 시간 초과 등) 다시 물어볼 일로 본다.
     * 공개 API 의 UnknownHostException 은 원인(GaiException, 숨은 API)의 글에 POSIX 오류 이름을 싣는다.
     * 안드로이드가 기억해 둔 실패에서는 원인이 빠지고 Bionic 의 글만 남는다
     */
    static boolean definitiveMiss(UnknownHostException error) {
        Throwable cause = error.getCause();
        if (cause != null) {
            String m = cause.getMessage();
            int at = m == null ? -1 : m.indexOf(" failed: ");
            if (at < 0) return false;
            String code = m.substring(at + 9);
            int space = code.indexOf(' ');
            if (space >= 0) code = code.substring(0, space);
            return code.equals("EAI_NONAME") || code.equals("EAI_NODATA");
        }
        String m = error.getMessage();
        int at = m == null ? -1 : m.lastIndexOf("\": ");
        String detail = at < 0 ? m : m.substring(at + 3);
        return "No address associated with hostname".equals(detail) || "Name or service not known".equals(detail);
    }
}
