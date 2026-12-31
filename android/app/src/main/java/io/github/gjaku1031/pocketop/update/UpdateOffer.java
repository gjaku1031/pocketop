package io.github.gjaku1031.pocketop.update;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.function.Consumer;

/**
 * 새 버전을 Pocketop 알림으로 묻는다 (결정 71): 설치 / 나중에. 설치를 누르면 받아서 시스템 설치 확인 창까지 간다.
 * 데스크탑이나 확장의 프로그램이 모니터에 떠 있으면 "모니터에서 연 프로그램이 닫혀요" 를 보이고, 나중에는 '나중에(종료 때)' 가 된다: 받아 두고 종료 타일이 설치한다.
 * <p>
 * 저절로 찾은 판은 조용한 권유다 ({@link PocketopRequest#offer}): 알림 타일과 시스템 알림에서 기다린다. 사람이 확인을 눌렀거나 설치를 누른 뒤
 * 다시 묻는 것은 손이 기다리는 일이라 창으로 뜬다.
 * 미룬 판은 앱이 다시 뜰 때까지, 또는 사람이 '업데이트 확인' 을 누를 때까지 다시 묻지 않는다. 폰에서 시험하는 debug 종류에는
 * 확인을 눌렀을 때만 묻는다 ({@link Installed#devBuild}).
 * <p>
 * 우분투 설치나 백업이 도는 동안에는 깔지 않는다: 깔리면 안드로이드가 앱을 내려 하던 일이 끊긴다. 설치를 눌렀으면 받아만 두고, 그 일이 끝나면 다시 묻는다.
 * 깔면 지금 우분투를 쓰지 못하는 판은 그것을 먼저 말하고, 사람이 고르기 전에는 받지도 종료 때 깔지도 않는다 ({@link Updater#strands}).
 * 저절로 깔지 않는 까닭은 시스템 확인 창이 Pocketop 이 앞에 있을 때만 뜨고, 그 사이 모니터에 프로그램이 떴을 수 있어서다.
 * 메인 스레드 전용, 안드로이드 API 를 쓰지 않는다.
 */
public final class UpdateOffer {
    /** 바깥 일. 운영은 PocketopCommands */
    public interface Port {
        /**
         * 우분투 데스크탑이나 확장의 프로그램이 모니터에 떠 있는지. 데스크탑 안의 창 하나하나는 앱이 모른다 (KWin 이 화면 한 장으로 준다).
         *
         * @return 떠 있으면 true (설치하면 닫힌다고 알린다)
         */
        boolean monitorOpen();
        /**
         * 알림에 세운다.
         *
         * @param r      물을 것
         * @param answer 답을 받을 곳 (메인 스레드)
         */
        void ask(PocketopRequest r, Consumer<Outcome> answer);
        /**
         * 세운 알림을 거둔다.
         *
         * @param key {@link PocketopRequest} 의 열쇠
         */
        void withdraw(String key);
        /**
         * 누른 일을 못 했다고 폰 머리줄에 알린다.
         *
         * @param text 보일 글 (앱의 언어)
         */
        void failed(String text);
        /**
         * 끊으면 안 되는 긴 일(우분투 설치·백업·가져오기)이 도는지. 끝나면 {@link UpdateOffer#workChanged} 를 부른다.
         *
         * @return 그 일의 이름 (앱의 언어). 없으면 null
         */
        String longWork();
        /**
         * 설치를 눌렀지만 긴 일이 끝나기를 기다린다고 폰 머리줄에 알린다.
         *
         * @param text 보일 글 (앱의 언어)
         */
        void waits(String text);
    }

    static final String KEY = "update-new";

    private final Updater updater;
    private final Port port;
    /** 지금 묻고 있는 판, 미룬 판, 종료 때 깔 판, 설치를 누른 판 (versionCode, 없으면 0) */
    private int asked, later, atQuit, going;
    /** 사람이 확인을 눌렀다: 다음 결과는 미룬 판이어도 묻는다 */
    private boolean wanted;
    /** 설치를 누른 판({@link #going})이 받아졌는데 긴 일이 끝나기를 기다린다 */
    private boolean waiting;

    /**
     * 묻는 쪽을 만든다. 만들 때 updater 의 바뀜을 듣기 시작한다 (프로세스만큼 산다).
     *
     * @param updater 새 버전을 알려 줄 쪽
     * @param port    알림·머리줄
     */
    public UpdateOffer(Updater updater, Port port) {
        this.updater = updater;
        this.port = port;
        updater.addObserver(this::changed);
    }

    /** 사람이나 명령이 확인을 시켰다. {@link Updater#check} 바로 앞에 부른다 */
    public void wanted() { wanted = true; }

    /**
     * 종료 타일이 깔아야 할 것이 받아져 있는지.
     *
     * @return '나중에(종료 때)' 로 미룬 판이 받아져 설치를 기다리면 true
     */
    public boolean readyAtQuit() { return atQuit != 0 && ready(atQuit); }

    private boolean ready(int version) {
        UpdateState s = updater.state();
        return s.phase == UpdateState.Phase.READY && s.release.versionCode == version;
    }

    private void changed() {
        UpdateState s = updater.state();
        int version = s.release == null ? 0 : s.release.versionCode;
        switch (s.phase) {
            case AVAILABLE:
            case READY:
                if (going == version && !installing) { forward(s); return; }
                if (going == version) { going = 0; installing = false; later = version; }   // 시스템 확인 창에서 취소했다
                // 종료 때 깔 것을 받아 둔다. 확인이 도는 중이면 Updater 가 흘리고, 확인이 끝나며 여기로 다시 온다
                if (atQuit == version && s.phase == UpdateState.Phase.AVAILABLE && !wanted) { updater.download(() -> { }); return; }
                if (asked == version && !wanted) return;
                boolean byHand = wanted;
                boolean ask = byHand || (version != later && version != atQuit && !updater.devBuild());
                wanted = false;
                if (ask) ask(s.release, byHand);
                break;
            case INSTALLING:
                if (going == version) installing = true;
                withdraw();
                break;
            case LATEST:
                wanted = false;
                withdraw();
                break;
            case FAILED:
                wanted = false;
                withdraw();
                if (going != 0) { going = 0; installing = false; port.failed(s.failure.reason.tile()); }
                break;
            default: break;
        }
    }

    /** 누른 판의 시스템 설치까지 갔다 */
    private boolean installing;

    /** 설치를 누른 판을 다음 단계로. 확인이 도는 중이면 Updater 가 흘리고, 확인이 끝나며 다시 불린다 */
    private void forward(UpdateState s) {
        if (s.phase != UpdateState.Phase.READY) { updater.download(() -> { }); return; }
        String work = port.longWork();
        if (work != null) {
            if (!waiting) port.waits(Texts.get(R.string.update_after_work, work));
            waiting = true;
        } else if (waiting) {
            waiting = false;
            going = 0;
            ask(s.release, true);
        } else updater.install();
    }

    /** 긴 일이 시작됐거나 끝났다 ({@link Port#longWork}): 그것을 기다리던 설치를 다시 묻는다 */
    public void workChanged() { if (waiting) changed(); }

    private void withdraw() {
        if (asked == 0) return;
        asked = 0;
        port.withdraw(KEY);
    }

    /** @param byHand 사람이 방금 누른 일에 이어 묻는다: 창으로 띄운다 */
    private void ask(Release r, boolean byHand) {
        boolean open = port.monitorOpen(), strands = Updater.strands(r);
        asked = r.versionCode;
        String text = Texts.get(R.string.update_offer_text);
        if (strands) text = Texts.get(R.string.update_strands) + "\n\n" + text;
        if (open) text += "\n\n" + Texts.get(R.string.update_closes_programs);
        String title = Texts.get(R.string.update_offer_title, r.label()), yes = Texts.get(R.string.notice_install_yes);
        String no = open && !strands ? Texts.get(R.string.update_later_quit) : null;
        port.ask(byHand ? PocketopRequest.act(KEY, title, text, yes, no) : PocketopRequest.offer(KEY, title, text, yes, no), o -> answered(r, open, o));
    }

    private void answered(Release r, boolean warned, Outcome o) {
        if (o != Outcome.ALLOWED && o != Outcome.DENIED) return;   // 거뒀거나 새 물음으로 갈렸다
        if (asked == r.versionCode) asked = 0;
        UpdateState s = updater.state();
        if (s.release == null || s.release.versionCode != r.versionCode) return;   // 그새 다른 판이나 채널이 됐다
        if (o == Outcome.DENIED) {
            later = r.versionCode;
            atQuit = warned && !Updater.strands(r) ? r.versionCode : 0;
            changed();
            return;
        }
        // 묻는 사이에 무엇이 떴다: 닫힌다는 것을 보이고 다시 묻는다
        if (!warned && port.monitorOpen()) { ask(r, true); return; }
        going = r.versionCode;
        installing = waiting = false;
        changed();
    }
}
