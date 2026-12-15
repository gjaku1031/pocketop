/*
 * Pocketop: 클립보드 기록(Klipper)을 트레이 밖에서 띄운다 (#486, 사용자 12-09: 클립보드는 아이콘만 숨기고 기능은 살림).
 * Plasma 6 의 Klipper 는 따로 도는 프로그램이 없고, 트레이의 클립보드 위젯이 plasmashell 안에 만든다. 위 막대 트레이에는 알림만 두므로
 * (pocketop-tray-notify.js, 트레이는 알림 서버 때문에 둔다 — F-48) 그 위젯이 쓰던 둘을 여기서 만든다:
 *   KlipperInterface → Klipper::self() 로 Klipper 를 만든다 (plasma-workspace klipperinterface.cpp): 복사한 창을 닫은 뒤에도 붙여넣기,
 *                      클립보드 기록, D-Bus org.kde.klipper (/klipper getClipboardContents 등)
 *   HistoryModel     → 클립보드 위젯이 쓰는 기록 모델 (컨테이너에서 이것만 두었을 때 붙여넣기는 살았지만 D-Bus 는 없었다)
 * 위젯이 숨김 칸에 있으면 트레이에 펼침 화살표가 늘 남는다 (Plasma 6.6.7 컨테이너에서 확인) — 그래서 트레이에 두지 않는다.
 * 플라즈마 비공개 모듈이라 main.qml 이 Loader 로 따로 읽는다: 모듈이 바뀌어 못 읽어도 이 파일만 실패하고 칩은 남는다.
 * 시험: tools/rootfs/plasma-container-test.sh (복사한 프로그램이 끝난 뒤 붙여넣기·D-Bus)
 */
import QtQuick
import org.kde.plasma.private.clipboard as Klipper

Item {
    Klipper.HistoryModel {}
    Klipper.KlipperInterface {}
}
