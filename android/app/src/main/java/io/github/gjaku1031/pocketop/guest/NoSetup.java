package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

/** 깔 줄 모르는 {@link UbuntuSetup}: 꽂기 전(단위 시험)과, 아직 만들지 않은 판이 쓴다. 우분투는 없고 어떤 일도 시작하지 않는다 */
public class NoSetup implements UbuntuSetup {
    /** 아무것도 깔지 않는 것을 만든다 */
    public NoSetup() { }

    @Override public boolean running() { return false; }
    @Override public boolean replaceStoppable() { return false; }
    @Override public Job job() { return null; }
    @Override public String step() { return ""; }
    @Override public long done() { return 0; }
    @Override public long total() { return 0; }
    @Override public String progress() { return ""; }
    @Override public String error() { return null; }
    @Override public boolean finishedOk() { return false; }
    @Override public boolean replaces() { return false; }
    @Override public String keptHome() { return null; }

    @Override public void addListener(Listener l) { }
    @Override public void removeListener(Listener l) { }
    @Override public Listener onGuestChanged(Runnable r) { return () -> { }; }
    @Override public void setGuestUsers(GuestUsers u) { }
    @Override public void clearGuestUsers(GuestUsers u) { }

    @Override public long freeBytes() { return 0; }
    @Override public long desktopFree() { return 0; }
    @Override public long baseFree() { return 0; }
    @Override public long baseDownload() { return 0; }
    @Override public long desktopDownload(String language) { return 0; }
    @Override public GuestSize size() { return new GuestSize(0, 0, freeBytes()); }

    @Override public boolean start(Job j, boolean keepHome) { return false; }
    @Override public GuestRun begin(Job j, boolean keepHome) { return null; }
    @Override public GuestRun lastRun(Job j) { return null; }
    @Override public boolean cancelReplace() { return false; }
    @Override public String resume() { return null; }
    @Override public void checksAfterStart() { }
    @NotShown("디버그 답")
    @Override public String debug(String command) { return "우분투 없음"; }

    @Override public boolean beforeDesktop() { return false; }
    @Override public void videoDecodeChanged() { }
    @Override public Note videoDecodeNote() { return null; }
    @Override public String videoDecode() { return Texts.get(R.string.video_decode_no_desktop); }
    @Override public Wine wine() { return Wine.OFF; }
    @Override public String wineFinishRetry() { return Texts.get(R.string.install_need_ubuntu); }
    @Override public boolean wineFinishLater() { return false; }
    @Override public boolean wineFinishHolding() { return false; }
    @Override public boolean wineFinishing() { return false; }
    @Override public boolean wineFinishNeeded() { return false; }
}
