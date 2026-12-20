package io.github.gjaku1031.pocketop.command;

/** 우분투를 지우거나 덮는 명령이 묻기 전에 사람에게 알려 줄 사실: 허용하기 전에 잃을 것을 알게. 명령의 뒷 스레드에서 불린다 */
public interface UbuntuFacts {
    /** @return 마지막 백업이 언제였나 ("3일 전" 같은 글, 앱의 언어) */
    String lastBackup();
    /** @return 데스크탑이 모니터에 떠 있는가: 내리면 거기서 연 프로그램이 닫힌다 (결정 71) */
    boolean monitorOpen();
    /**
     * 사람이 고른 파일의 보일 이름을 찾는다.
     *
     * @param picked {@link Call#picked} 의 주소
     * @return 파일 이름 (허용 창에 보임)
     */
    String fileName(String picked);
}
