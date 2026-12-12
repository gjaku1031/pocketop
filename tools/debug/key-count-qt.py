#!/usr/bin/env python3
"""key-count.sh --qt 의 기록 쪽: 우분투 안에서 돈다 (#98). Qt 입력란 하나를 띄워, 그 입력란이 받은 것을 파일에 이어 적는다.

usage: key-count-qt.py <기록 파일>
Kate·Dolphin 같은 KDE 앱과 같은 길이다 (Qt 의 Wayland 키와 입력기). 터미널이 raw 로 받는 것과 같은 꼴로 적는다:
글자는 그대로, 백스페이스 0x7f, Enter \\r, Ctrl+글자는 제어 문자. 혼자 되풀이된 키(자동 반복)도 친 것과 똑같이 적는다.
입력란에는 아무것도 넣지 않는다 (지우기와 단축키가 기록과 따로 놀지 않게).
"""
import sys

from PyQt6.QtCore import Qt
from PyQt6.QtWidgets import QApplication, QPlainTextEdit


class Box(QPlainTextEdit):
    def __init__(self, path):
        super().__init__()
        self.out = open(path, "wb", buffering=0)
        self.setAttribute(Qt.WidgetAttribute.WA_InputMethodEnabled, True)
        self.setWindowTitle("key-count")

    def put(self, text):
        self.out.write(text.encode())

    def keyPressEvent(self, e):
        key, text = e.key(), e.text()
        if key == Qt.Key.Key_Backspace:
            self.put("\x7f")
        elif key in (Qt.Key.Key_Return, Qt.Key.Key_Enter):
            self.put("\r")
        elif e.modifiers() & Qt.KeyboardModifier.ControlModifier:
            if Qt.Key.Key_A.value <= key <= Qt.Key.Key_Z.value:
                self.put(chr(key - Qt.Key.Key_A.value + 1))
        elif text and text.isprintable():
            self.put(text)
        e.accept()

    def inputMethodEvent(self, e):
        if e.commitString():
            self.put(e.commitString())
        e.accept()


def main():
    app = QApplication(sys.argv[:1])
    box = Box(sys.argv[1])
    box.resize(900, 500)
    box.show()
    box.activateWindow()
    box.setFocus()
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
