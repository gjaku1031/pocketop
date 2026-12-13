package io.github.gjaku1031.pocketop.mcp;

/** 우분투를 지우거나 덮는 명령이 묻기 전에 사람에게 알려 줄 사실 (#17). 명령의 뒷 스레드에서 불린다 */
public interface UbuntuFacts {
    /** 마지막 백업이 언제였나 ("3일 전" 같은 글) */
    String lastBackup();
    /** 데스크탑이나 확장의 프로그램이 모니터에 떠 있다: 내리면 거기서 연 프로그램이 닫힌다 (결정 71) */
    boolean monitorOpen();
    /** 사람이 고른 파일({@link Call#picked})의 보일 이름 */
    String fileName(String picked);
}
