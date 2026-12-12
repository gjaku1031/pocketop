#!/usr/bin/env python3
"""key-count.sh --chrome 의 기록 쪽: 우분투 안에서 돈다 (#98). 입력란 하나짜리 페이지를 주고, 그 입력란이 받은 것을 파일에 이어 적는다.

usage: key-count-page.py <기록 파일> [포트=18098]
페이지는 터미널이 raw 로 받는 것과 같은 꼴로 적는다: 글자는 그대로, 백스페이스 0x7f, Enter \\r, Ctrl+글자는 제어 문자.
백스페이스·Enter·Ctrl 조합은 페이지가 먹는다 (입력란을 지우거나 브라우저 단축키로 가지 않게).
Ctrl+N·T·W 는 페이지가 막을 수 없다: 넣지 않는다 (key-count.sh 가 뺀다).
"""
import http.server
import sys

PAGE = """<!doctype html><meta charset=utf-8><title>key-count</title>
<textarea id=t autofocus style="width:95%;height:85vh;font-size:20px"></textarea>
<script>
const t = document.getElementById('t');
let buf = '', chain = Promise.resolve();
// 받은 차례대로 하나씩 보낸다 (동시에 보내면 서버에 닿는 차례가 바뀔 수 있다)
function send(s) {
  buf += s;
  chain = chain.then(() => { if (!buf) return; const b = buf; buf = ''; return fetch('/k', {method: 'POST', body: b}); });
}
t.addEventListener('keydown', e => {
  if (e.isComposing || e.keyCode === 229) return;
  if (e.key === 'Backspace') { send('\\x7f'); e.preventDefault(); }
  else if (e.key === 'Enter') { send('\\r'); e.preventDefault(); }
  else if (e.ctrlKey && e.key.length === 1) { send(String.fromCharCode(e.key.toLowerCase().charCodeAt(0) & 31)); e.preventDefault(); }
});
t.addEventListener('compositionend', e => send(e.data));
t.addEventListener('beforeinput', e => { if (e.inputType === 'insertText' && !e.isComposing && e.data) send(e.data); });
t.addEventListener('blur', () => setTimeout(() => t.focus(), 0));
</script>
""".encode()


def main():
    record, port = sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 18098

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(PAGE)))
            self.end_headers()
            self.wfile.write(PAGE)

        def do_POST(self):
            body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            with open(record, "ab") as f:
                f.write(body)
            self.send_response(204)
            self.end_headers()

        def log_message(self, *args):
            pass

    open(record, "wb").close()
    http.server.HTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    main()
