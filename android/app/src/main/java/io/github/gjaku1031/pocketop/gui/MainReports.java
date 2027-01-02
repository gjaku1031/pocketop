package io.github.gjaku1031.pocketop.gui;

import static io.github.gjaku1031.pocketop.gui.DesktopCodes.*;

import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 데스크탑 서비스가 메인 프로세스에 보내는 쪽: 데스크탑의 상태, 커서 그림, 복사한 글. 받는 Binder 는 메인이 붙을 때마다 새로 준다
 * ({@link DesktopStub#watch}). 붙은 메인이 없으면 버린다: 새로 붙을 때 지금 것을 다시 알리는 일은 {@link GuiService} 가 한다. 어느 스레드에서나 부른다
 */
final class MainReports {
    private volatile IBinder main;

    /** 이제 이 메인에 보낸다 */
    void to(IBinder main) { this.main = main; }

    /** 데스크탑의 상태 ({@link DesktopCodes#DESKTOP_UP} 등) */
    void desktop(int state) { number(T_DESKTOP_STATE, state); }

    /** 브라우저 앞으로가 끝났다 */
    void browserShown(boolean ok) { number(T_BROWSER_SHOWN, ok ? 1 : 0); }

    /**
     * 폰 출력의 상태 ({@link DesktopCodes#PHONE_ABSENT} 등). 메인이 죽었으면 새로 붙을 때까지 더 보내지 않는다.
     *
     * @return 보냈으면 true. 아니면 부르는 쪽이 다시 보낸다
     */
    boolean phone(int state) {
        IBinder to = main;
        if (to == null) return false;
        Parcel d = Parcel.obtain();
        try {
            d.writeInt(state);
            return to.transact(T_PHONE_STATE, d, null, IBinder.FLAG_ONEWAY);
        } catch (Exception e) {
            Log.w(TAG, "폰 출력 상태 알림 실패", e);
            lost(to);
            return false;
        } finally { d.recycle(); }
    }

    /** 모니터와 폰 출력의 배치 ({@code PhoneOutputLayout.line}). 둘째가 없거나 아직 모르면 null */
    void phoneLayout(String line) {
        IBinder to = main;
        if (to == null) return;
        Parcel d = Parcel.obtain();
        try {
            d.writeString(line);
            to.transact(T_PHONE_LAYOUT, d, null, IBinder.FLAG_ONEWAY);
        } catch (Exception e) {
            Log.w(TAG, "두 화면의 배치를 알리지 못함", e);
        } finally { d.recycle(); }
    }

    /** 데스크탑에서 복사한 글과, 복사한 앱이 비밀로 표시했는지. 글 내용은 로그에 쓰지 않는다 */
    void clipboard(String text, boolean secret) {
        if (text != null) clipboard(text.getBytes(StandardCharsets.UTF_8), secret);
    }

    /** 데스크탑에서 넘기지 않는 것(그림, 파일)을 복사했다: 메인이 다시 넣으려고 쥔 앞의 글은 이제 옛것이다 */
    void clipboardMovedOn() { clipboard((byte[]) null, false); }

    private void clipboard(byte[] utf8, boolean secret) {
        IBinder to = main;
        if (to == null) { Log.w(TAG, "데스크탑 복사: 받을 메인 프로세스가 없어 버림"); return; }
        Parcel d = Parcel.obtain();
        try {
            d.writeByteArray(utf8);
            d.writeInt(secret ? 1 : 0);
            to.transact(T_GUEST_CLIPBOARD, d, null, IBinder.FLAG_ONEWAY);
        } catch (Exception e) {   // 큰 글이면 TransactionTooLargeException (oneway 버퍼 한도)
            Log.w(TAG, "데스크탑 복사 " + (utf8 == null ? 0 : utf8.length) + "바이트를 메인 프로세스에 넘기지 못함: " + e.getClass().getSimpleName());
        } finally { d.recycle(); }
    }

    /** 게스트가 정한 커서 그림. 꼴은 {@link GuestCursor}, n 은 채운 칸 수 */
    void cursor(int[] snapshot, int n) {
        IBinder to = main;
        if (to == null) return;
        Parcel d = Parcel.obtain();
        try {
            d.writeIntArray(Arrays.copyOf(snapshot, n));
            to.transact(T_GUEST_CURSOR, d, null, IBinder.FLAG_ONEWAY);
        } catch (DeadObjectException e) {
            lost(to);
        } catch (Exception e) {
            Log.w(TAG, "게스트 커서 그림 보내기", e);
        } finally { d.recycle(); }
    }

    /** 메인 프로세스가 죽었다: 새로 붙으면 새 받는 쪽을 준다 */
    private void lost(IBinder to) { if (main == to) main = null; }

    private void number(int code, int value) {
        IBinder to = main;
        if (to == null) return;
        Parcel d = Parcel.obtain();
        try {
            d.writeInt(value);
            to.transact(code, d, null, IBinder.FLAG_ONEWAY);
        } catch (Exception e) {
            Log.w(TAG, "메인 프로세스에 알리지 못함: 번호 " + code + ", 값 " + value, e);
        } finally { d.recycle(); }
    }
}
