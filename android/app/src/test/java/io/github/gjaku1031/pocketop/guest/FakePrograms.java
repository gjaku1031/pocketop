package io.github.gjaku1031.pocketop.guest;

/** 내릴 프로그램이 없다 */
final class FakePrograms implements GuestInstall.Programs {
    @Override public Runnable hold() { return () -> { }; }
    @Override public void changed() { }
}
