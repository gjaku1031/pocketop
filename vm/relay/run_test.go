package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/binary"
	"fmt"
	"io"
	"math/rand/v2"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"testing"
	"time"
)

func TestRunSeparatesOutputs(t *testing.T) {
	b := newBench(t)
	r := b.opened(object{"open": "run", "argv": sh("printf out; printf err >&2; exit 3")}).finish()
	if r.out != "out" || r.err != "err" || r.code != 3 || r.signal != 0 {
		t.Fatalf("%+v", r)
	}
}

// 섞어 달라고 하면 쓴 차례 그대로 온다. 앱에서 섞으면 두 파이프를 읽는 차례에 달린다.
func TestRunMergesErrorsInOrder(t *testing.T) {
	b := newBench(t)
	want := strings.Repeat("a\nb\n", 50)
	for range 20 {
		r := b.opened(object{"open": "run", "argv": sh("for i in $(seq 50); do echo a; echo b >&2; done"), "merge": true}).finish()
		if r.out != want || r.err != "" {
			t.Fatalf("%q %q", r.out, r.err)
		}
	}
}

func TestRunEnvironment(t *testing.T) {
	b := newBench(t)
	dir := t.TempDir()
	r := b.opened(object{"open": "run", "argv": sh(`echo "$PWD|$A|$HOME|$TERM"`), "cwd": dir, "env": object{"A": "가 나", "HOME": "/x"}}).finish()
	if r.out != dir+"|가 나|/x|\n" {
		t.Fatalf("%q", r.out)
	}
}

func TestRunFailures(t *testing.T) {
	b := newBench(t)
	for _, c := range []struct {
		head object
		code string
	}{
		{object{"open": "run", "argv": []string{"no-such-program"}}, "not-found"},
		{object{"open": "run", "argv": []string{"/no/such"}}, "not-found"},
		{object{"open": "run", "argv": []string{"/etc/passwd"}}, "denied"},
		{object{"open": "run", "argv": []string{"/etc"}}, "is-directory"},
		{object{"open": "run", "argv": []string{"ls"}, "cwd": "/no/such"}, "not-found"},
		{object{"open": "run", "argv": []string{"ls"}, "cwd": "/etc/passwd"}, "not-directory"},
		{object{"open": "run", "argv": []string{"ls"}, "user": "no-such-user"}, "no-user"},
		{object{"open": "run"}, "bad-request"},
		{object{"open": "pty", "argv": []string{"ls"}, "size": []int{1, 2}}, "bad-request"},
		{object{"open": "pty", "argv": []string{"ls"}, "size": []int{70000, 2, 0, 0}}, "bad-request"},
		{object{"open": "dance"}, "unknown"},
	} {
		if _, r := b.open(c.head); r["ok"] != false || r["error"] != c.code {
			t.Errorf("%v → %v, want %s", c.head, r, c.code)
		}
	}
	a := b.dial(portOpen)
	a.Write([]byte("GET / HTTP/1.1\r\n\r\n"))
	if r := a.reply(); r["error"] != "bad-request" {
		t.Errorf("%v", r)
	}
}

func TestRunStdinAndEnd(t *testing.T) {
	b := newBench(t)
	a := b.opened(object{"open": "run", "argv": []string{"cat"}})
	a.send(frameStdin, []byte("하나\n"))
	a.send(frameStdin, []byte("둘\n"))
	a.send(frameEnd, nil)
	if r := a.finish(); r.out != "하나\n둘\n" || r.code != 0 {
		t.Fatalf("%+v", r)
	}
}

// 창을 지키며 큰 입력을 보내고 그대로 돌려받는다.
func TestRunLargeInputWithinTheWindow(t *testing.T) {
	b := newBench(t)
	a := b.opened(object{"open": "run", "argv": []string{"cat"}})
	want := make([]byte, 8<<20+123)
	rand.NewChaCha8([32]byte{1}).Read(want)

	var mu sync.Mutex
	room := sync.NewCond(&mu)
	left := stdinWindow
	go func() {
		for off := 0; off < len(want); {
			mu.Lock()
			for left == 0 {
				room.Wait()
			}
			n := min(left, 30000, len(want)-off)
			left -= n
			mu.Unlock()
			a.send(frameStdin, want[off:off+n])
			off += n
		}
		a.send(frameEnd, nil)
	}()
	var got bytes.Buffer
	buf := make([]byte, maxFrame)
	for {
		kind, body, err := readFrame(a, buf)
		if err != nil {
			t.Fatal(err)
		}
		switch kind {
		case frameStdout:
			got.Write(body)
		case frameWindow:
			mu.Lock()
			left += int(le32(body))
			room.Signal()
			mu.Unlock()
		case frameExit:
			if !bytes.Equal(got.Bytes(), want) {
				t.Fatalf("got %d bytes, want %d", got.Len(), len(want))
			}
			return
		}
	}
}

// 입력을 읽지 않는 프로그램에게 창 가득 보낸 뒤에도 신호는 닿아야 한다.
func TestSignalPassesUnreadInput(t *testing.T) {
	for _, kind := range []string{"run", "pty"} {
		b := newBench(t)
		a := b.opened(object{"open": kind, "argv": sh("trap 'echo got; exit 7' INT; echo ready; while :; do sleep 0.05; done")})
		a.until("ready")
		for range stdinWindow / 1024 {
			a.send(frameStdin, bytes.Repeat([]byte{'x'}, 1024))
		}
		a.send(frameSignal, []byte{byte(syscall.SIGINT)})
		if r := a.finish(); !strings.Contains(r.out, "got") || r.code != 7 {
			t.Fatalf("%s: %q %d", kind, tail(r.out), r.code)
		}
	}
}

func TestInputBeyondTheWindowIsCutOff(t *testing.T) {
	b := newBench(t)
	a := b.opened(object{"open": "run", "argv": []string{"sleep", "30"}})
	for range 2 * stdinWindow / maxFrame {
		a.send(frameStdin, make([]byte, maxFrame))
	}
	if r := a.finish(); r.signal != byte(syscall.SIGHUP) {
		t.Fatalf("%+v", r)
	}
}

func TestExitBySignal(t *testing.T) {
	b := newBench(t)
	a := b.opened(object{"open": "run", "argv": []string{"sleep", "30"}})
	a.send(frameSignal, []byte{byte(syscall.SIGTERM)})
	if r := a.finish(); r.code != 143 || r.signal != 15 {
		t.Fatalf("%+v", r)
	}
}

func size(cols, rows, x, y uint16) []byte {
	var b [8]byte
	for i, v := range []uint16{cols, rows, x, y} {
		binary.LittleEndian.PutUint16(b[2*i:], v)
	}
	return b[:]
}

func TestPtySize(t *testing.T) {
	b := newBench(t)
	// trap 으로 SIGWINCH 를 받는 셸: 커널이 신호까지 보내는지 본다
	a := b.opened(object{"open": "pty", "argv": sh("stty size; trap 'stty size; exit' WINCH; echo ready; while :; do sleep 0.05; done"), "size": []int{120, 40, 1920, 1080}})
	if out := a.until("ready"); !strings.Contains(out, "40 120") {
		t.Fatalf("%q", out)
	}
	a.send(frameSize, size(200, 50, 2560, 1440))
	if r := a.finish(); !strings.Contains(r.out, "50 200") {
		t.Fatalf("%q", r.out)
	}
}

func TestPtyPixels(t *testing.T) {
	b := newBench(t)
	script := `import fcntl,struct,termios;print(struct.unpack("4H",fcntl.ioctl(0,termios.TIOCGWINSZ,b"0"*8)))`
	if _, err := os.Stat("/usr/bin/python3"); err != nil {
		t.Skip("python3 이 없다")
	}
	r := b.opened(object{"open": "pty", "argv": []string{"python3", "-c", script}, "size": []int{120, 40, 1920, 1080}}).finish()
	if !strings.Contains(r.out, "(40, 120, 1920, 1080)") {
		t.Fatalf("%q", r.out)
	}
}

// 셸에서 돌던 프로그램만 Ctrl+C 를 받고 셸은 남는다. 글자(0x03)와 신호 틀 둘 다.
func TestPtyInterruptsTheFrontProgram(t *testing.T) {
	b := newBench(t)
	for name, interrupt := range map[string]func(a *app){
		"key":    func(a *app) { a.send(frameStdin, []byte{3}) },
		"signal": func(a *app) { a.send(frameSignal, []byte{byte(syscall.SIGINT)}) },
	} {
		a := b.opened(object{"open": "pty", "argv": []string{"bash", "--norc", "--noprofile", "-i"}, "env": object{"PS1": "$ "}})
		a.send(frameStdin, []byte("echo sta''rt; sleep 30; echo la''st=$?\n"))
		a.until("start\r\n")
		time.Sleep(200 * time.Millisecond) // sleep 이 앞쪽 그룹이 될 틈
		interrupt(a)
		a.send(frameStdin, []byte("echo still''here\n"))
		a.until("stillhere")
		a.send(frameStdin, []byte("exit 5\n"))
		if r := a.finish(); r.code != 5 {
			t.Fatalf("%s: %+v", name, r)
		}
	}
}

func TestPtyKillsTheStartedProgram(t *testing.T) {
	b := newBench(t)
	a := b.opened(object{"open": "pty", "argv": []string{"bash", "--norc", "--noprofile", "-i"}})
	a.send(frameStdin, []byte("echo re''ady; sleep 30\n"))
	a.until("ready\r\n")
	time.Sleep(200 * time.Millisecond)
	a.send(frameSignal, []byte{byte(syscall.SIGKILL), 1})
	if r := a.finish(); r.code != 137 {
		t.Fatalf("%+v", r)
	}
}

// 가운데에 끊기면 터미널의 프로그램이 SIGHUP 을 받는다.
func TestDisconnectHangsUp(t *testing.T) {
	b := newBench(t)
	for _, kind := range []string{"run", "pty"} {
		dir := t.TempDir()
		mark, pid := filepath.Join(dir, "hup"), filepath.Join(dir, "pid")
		a := b.opened(object{"open": kind, "argv": sh(fmt.Sprintf("trap 'echo x > %s; exit' HUP; echo $$ > %s; echo ready; while :; do sleep 0.05; done", mark, pid))})
		a.until("ready")
		a.Close()
		eventually(t, kind+" got SIGHUP", func() bool { _, err := os.Stat(mark); return err == nil && !alive(pid) })
	}
	eventually(t, "no jobs left", func() bool { return b.jobs.Load() == 0 })
}

// 앱이 읽지 않는 동안에 끊겨도 (relay 가 쓰다가 막힌 채) 프로그램이 정리된다.
func TestDisconnectWhileOutputIsBlocked(t *testing.T) {
	b := newBench(t)
	pid := filepath.Join(t.TempDir(), "pid")
	a := b.opened(object{"open": "pty", "argv": sh("echo $$ > " + pid + "; exec yes")})
	time.Sleep(500 * time.Millisecond)
	a.Close()
	eventually(t, "yes is gone", func() bool { return !alive(pid) && b.jobs.Load() == 0 })
}

// 뒤에 남은 자식이 출력을 쥐고 있어도 띄운 프로그램이 끝나면 끝난다.
func TestExitDoesNotWaitForBackground(t *testing.T) {
	b := newBench(t)
	for _, kind := range []string{"run", "pty"} {
		start := time.Now()
		r := b.opened(object{"open": kind, "argv": sh("trap '' HUP; sleep 3 & echo done")}).finish()
		if !strings.HasPrefix(r.out, "done") || time.Since(start) > 2*time.Second {
			t.Fatalf("%s: %q in %v", kind, r.out, time.Since(start))
		}
	}
}

// 뒤에 남은 자식이 쉬지 않고 써도 띄운 프로그램이 끝나면 끝난다. 띄운 프로그램이 쓴 것은 다 온다.
// HUP 을 무시한 셸은 닫힌 터미널에 쓰다 실패해도 계속 돈다. 그것이 nohup 의 뜻이라 relay 는 그대로 두고, 여기서 거둔다.
func TestExitDoesNotWaitForChattyBackground(t *testing.T) {
	b := newBench(t)
	for _, kind := range []string{"run", "pty"} {
		for _, chat := range []string{"while :; do echo tick; sleep 0.05; done", "exec yes"} {
			pid := filepath.Join(t.TempDir(), "pid")
			t.Cleanup(func() { reap(t, pid) })
			start := time.Now()
			r := b.opened(object{"open": kind, "argv": sh("trap '' HUP; (" + chat + ") & echo $! > " + pid + "; head -c 50000 /dev/zero | tr '\\0' z; exit 4")}).finish()
			if took := time.Since(start); took > 4*time.Second || r.code != 4 || strings.Count(r.out, "z") != 50000 {
				t.Fatalf("%s %q: code %d, %d z in %v", kind, chat, r.code, strings.Count(r.out, "z"), took)
			}
			eventually(t, "no jobs", func() bool { return b.jobs.Load() == 0 })
		}
	}
}

// reap 은 시험이 남긴 프로세스를 끝낸다.
func reap(t *testing.T, pidFile string) {
	t.Helper()
	b, err := os.ReadFile(pidFile)
	if err != nil {
		t.Fatal(err)
	}
	pid, err := strconv.Atoi(trim(b))
	if err != nil || pid <= 1 {
		t.Fatalf("pid %q", b)
	}
	if alive(pidFile) {
		syscall.Kill(pid, syscall.SIGKILL)
	}
	eventually(t, "the child left behind is gone", func() bool { return !alive(pidFile) })
}

// 앱이 끊었으면 뒤에 남은 자식이 쓰더라도 relay 는 더 읽지 않는다: 자식은 닫힌 파이프에 쓰다가 끝난다.
func TestDisconnectEndsChattyBackground(t *testing.T) {
	b := newBench(t)
	pid := filepath.Join(b.runDir, "pid")
	a := b.opened(object{"open": "run", "argv": sh("(while :; do echo tick; sleep 0.05; done) & echo $! > " + pid)})
	a.until("tick")
	a.Close()
	eventually(t, "the child is gone", func() bool { return !alive(pid) })
	eventually(t, "no jobs", func() bool { return b.jobs.Load() == 0 })
}

// 큰 출력을 느리게 읽는다. 프로그램은 진작 끝났어도 마지막 바이트까지 와야 한다.
func TestSlowReaderGetsEverything(t *testing.T) {
	b := newBench(t)
	const n = 3 << 20
	for _, kind := range []string{"run", "pty"} {
		a := b.opened(object{"open": kind, "argv": sh(fmt.Sprintf("stty -opost 2>/dev/null; head -c %d /dev/zero | tr '\\0' z; printf END", n))})
		a.stream.(interface{ SetReadBuffer(int) error }).SetReadBuffer(32 << 10)
		var out int
		var last []byte
		buf := make([]byte, maxFrame)
		for i := 0; ; i++ {
			if i%16 == 0 && i < 1600 {
				time.Sleep(10 * time.Millisecond)
			}
			kind, body, err := readFrame(a, buf)
			if err != nil {
				t.Fatal(err)
			}
			if kind == frameExit {
				break
			}
			if kind == frameStdout {
				out += len(body)
				last = append(last, body...)
				last = last[max(0, len(last)-3):]
			}
		}
		if out != n+3 || string(last) != "END" {
			t.Fatalf("%s: %d bytes, last %q", kind, out, last)
		}
	}
}

func TestLargeOutput(t *testing.T) {
	b := newBench(t)
	want := filepath.Join(t.TempDir(), "big")
	data := make([]byte, 64<<20)
	rand.NewChaCha8([32]byte{2}).Read(data)
	os.WriteFile(want, data, 0o600)
	start := time.Now()
	r := b.opened(object{"open": "run", "argv": []string{"cat", want}}).finish()
	if sha256.Sum256([]byte(r.out)) != sha256.Sum256(data) {
		t.Fatalf("%d bytes differ", len(r.out))
	}
	t.Logf("run: %.0f MB/s", 64/time.Since(start).Seconds())
}

// woven 은 out 이 one 두 벌을 저마다의 차례대로 섞은 것인지다.
func woven(out, one string) bool {
	if len(out) != 2*len(one) {
		return false
	}
	ways := map[int]bool{0: true} // 첫 벌에서 쓴 바이트의 수로 될 수 있는 것
	for k := range len(out) {
		next := map[int]bool{}
		for n := range ways {
			if n < len(one) && one[n] == out[k] {
				next[n+1] = true
			}
			if m := k - n; m < len(one) && one[m] == out[k] {
				next[n] = true
			}
		}
		ways = next
	}
	return len(ways) > 0
}

// 동시에 64개. 저마다 제 pty 와 제 크기를 가지고, 서로 섞이지 않는다.
func TestSixtyFourAtOnce(t *testing.T) {
	b := newBench(t)
	var wg sync.WaitGroup
	apps := make([]*app, 64)
	for i := range apps {
		apps[i] = b.opened(object{"open": "pty", "argv": []string{"cat"}, "size": []int{100 + i, 30, 0, 0}})
	}
	if n := b.jobs.Load(); n != 64 {
		t.Fatalf("%d jobs", n)
	}
	for i, a := range apps {
		wg.Go(func() {
			for n := range 50 {
				a.send(frameStdin, []byte(strconv.Itoa(i)+":"+strconv.Itoa(n)+"\n"))
			}
			a.send(frameStdin, []byte{4}) // Ctrl+D
			r := a.finish()
			var want strings.Builder
			for n := range 50 {
				fmt.Fprintf(&want, "%d:%d\r\n", i, n)
			}
			// 메아리와 cat 의 출력이 섞여 온다. 커널은 메아리를 cat 이 쓰는 줄의 글과 줄바꿈 사이에도 끼운다
			if !woven(r.out, want.String()) {
				t.Errorf("terminal %d: %d bytes, not two copies of %d: %q", i, len(r.out), want.Len(), r.out)
			}
		})
	}
	wg.Wait()
	eventually(t, "no jobs left", func() bool { return b.jobs.Load() == 0 })
}

// 바이트가 어떻게 쪼개져 와도 같다.
func TestHeadAndFramesInPieces(t *testing.T) {
	b := newBench(t)
	a := b.dial(portOpen)
	var all bytes.Buffer
	all.WriteString(`{"open":"run","argv":["cat"]}` + "\n")
	f := &frameWriter{w: &all}
	f.send(frameStdin, append(make([]byte, frameHeader), "abc"...), 3)
	f.empty(frameEnd)
	for _, c := range all.Bytes() {
		a.Write([]byte{c})
	}
	a.reply()
	if r := a.finish(); r.out != "abc" {
		t.Fatalf("%+v", r)
	}
	// 답을 기다리지 않고 한꺼번에
	a = b.dial(portOpen)
	a.Write(all.Bytes())
	a.reply()
	if r := a.finish(); r.out != "abc" {
		t.Fatalf("%+v", r)
	}
}

func TestBrokenFrameEndsTheJob(t *testing.T) {
	b := newBench(t)
	a := b.opened(object{"open": "run", "argv": []string{"sleep", "30"}})
	a.Write([]byte{0, 0xff, 0xff, 0xff, 0x7f})
	if r := a.finish(); r.code != 129 {
		t.Fatalf("%+v", r)
	}
}

// 입력을 닫은 프로그램에게 보내도 앱의 창이 돌아온다.
func TestInputToADeafProgram(t *testing.T) {
	b := newBench(t)
	a := b.opened(object{"open": "run", "argv": sh("exec 0<&-; echo ready; sleep 1")})
	a.until("ready")
	for range stdinWindow / maxFrame {
		a.send(frameStdin, make([]byte, maxFrame))
	}
	if r := a.finish(); r.window != stdinWindow {
		t.Fatalf("window %d", r.window)
	}
}

func TestFrameSamples(t *testing.T) {
	for _, s := range samples(t).Frames {
		body, want := unhex(t, s.Body), unhex(t, s.Hex)
		var out bytes.Buffer
		(&frameWriter{w: &out}).send(s.Kind, append(make([]byte, frameHeader), body...), len(body))
		if !bytes.Equal(out.Bytes(), want) {
			t.Errorf("%s: % x, want % x", s.Name, out.Bytes(), want)
		}
		kind, got, err := readFrame(bytes.NewReader(want), make([]byte, maxFrame))
		if err != nil || kind != s.Kind || !bytes.Equal(got, body) {
			t.Errorf("%s: read %d % x %v", s.Name, kind, got, err)
		}
	}
	if _, _, err := readFrame(bytes.NewReader([]byte{0, 1}), nil); err != io.ErrUnexpectedEOF {
		t.Error(err)
	}
}
