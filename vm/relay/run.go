package main

import (
	"bufio"
	"context"
	"encoding/binary"
	"io"
	"log"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
)

type runHead struct {
	Argv []string          `json:"argv"`
	User string            `json:"user"`
	Cwd  string            `json:"cwd"`
	Env  map[string]string `json:"env"`
	Size []uint16          `json:"size"` // 칸, 줄, 가로 px, 세로 px
	// 표준 오류를 표준 출력과 같은 파이프로 받는다. 앱에서 섞으면 쓴 차례를 잃는다
	Merge bool `json:"merge"`
}

// 띄운 프로그램이 끝난 뒤에도 뒤에 남은 자식이 출력을 쥐고 있을 수 있다. 그 자식이 마저 쓰는 것(bash 의 >(tee …) 같은 것)을
// 받으려고 afterExit 동안 조용할 때까지 읽되, 자식이 계속 써도 afterExitMax 를 넘기지 않는다
const (
	afterExit    = 200 * time.Millisecond
	afterExitMax = time.Second
	// 커널이 쥐고 있을 수 있는 출력의 끝: 파이프 하나는 보통 사용자가 1MB 까지 키울 수 있다 (pipe-max-size). pty 는 훨씬 작다
	maxPending = 1 << 20
)

const guestPath = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

func openRun(r *relay, c *conn, head []byte) error    { return r.run(c, head, false) }
func openPtyRun(r *relay, c *conn, head []byte) error { return r.run(c, head, true) }

// job 은 앱이 띄운 프로그램 하나다.
type job struct {
	cmd    *exec.Cmd
	out    *frameWriter
	pty    *os.File // 표준 입출력이 pty 면 그 앱 쪽 끝, 아니면 nil
	stdin  *os.File
	outs   []*os.File // 프로그램의 출력. pty 면 그 하나
	input  *inputQueue
	exited atomic.Bool
	ended  time.Time // exited 가 참이 된 때
}

func (r *relay) run(c *conn, line []byte, pty bool) error {
	var h runHead
	if err := parse(line, &h); err != nil {
		return err
	}
	if len(h.Argv) == 0 || h.Argv[0] == "" {
		return failf("bad-request", "argv is empty")
	}
	if len(h.Size) != 0 && len(h.Size) != 4 {
		return failf("bad-request", "size needs cols, rows, xpixel, ypixel")
	}
	a, err := r.account(h.User)
	if err != nil {
		return err
	}
	if pty {
		startUserSystemd(a)
	}
	env := baseEnv(a, pty)
	for k, v := range h.Env {
		env[k] = v
	}
	cwd := h.Cwd
	if cwd == "" {
		// 홈이 아직 없는 계정으로도 돌 수 있어야 한다 (initrd, 시스템 사용자)
		if cwd = a.home; a.do(func() error { _, err := os.Stat(cwd); return err }) != nil {
			cwd = "/"
		}
	} else if err := a.do(func() error { return isDir(cwd) }); err != nil {
		return err
	}
	program, err := lookProgram(a, h.Argv[0], env["PATH"], cwd)
	if err != nil {
		return err
	}

	j := &job{out: &frameWriter{w: c}, input: newInputQueue()}
	j.cmd = &exec.Cmd{Path: program, Args: h.Argv, Dir: cwd, SysProcAttr: &syscall.SysProcAttr{Credential: a.credential(), Setsid: true}}
	for k, v := range env {
		j.cmd.Env = append(j.cmd.Env, k+"="+v)
	}
	var far []*os.File // 프로그램 쪽 끝
	if pty {
		var size winsize
		if len(h.Size) == 4 {
			size = winsize{cols: h.Size[0], rows: h.Size[1], xpixel: h.Size[2], ypixel: h.Size[3]}
		}
		master, tty, err := openPty(a, size)
		if err != nil {
			return err
		}
		j.pty, j.stdin, j.outs, far = master, master, []*os.File{master}, []*os.File{tty}
		j.cmd.Stdin, j.cmd.Stdout, j.cmd.Stderr = tty, tty, tty
		j.cmd.SysProcAttr.Setctty = true // Ctty 0 = 표준 입력
	} else {
		var near []*os.File
		pipes := 3
		if h.Merge {
			pipes = 2
		}
		for range pipes {
			rd, wr, err := os.Pipe()
			if err != nil {
				closeAll(near)
				closeAll(far)
				return err
			}
			if len(near) == 0 {
				near, far = append(near, wr), append(far, rd)
			} else {
				near, far = append(near, rd), append(far, wr)
			}
		}
		j.stdin, j.outs = near[0], near[1:]
		j.cmd.Stdin, j.cmd.Stdout, j.cmd.Stderr = far[0], far[1], far[len(far)-1]
	}
	err = j.cmd.Start()
	closeAll(far)
	if err != nil {
		j.stdin.Close()
		closeAll(j.outs)
		return err
	}
	resetOOM(j.cmd.Process.Pid)

	started := c.writeLine(struct {
		OK  bool `json:"ok"`
		Pid int  `json:"pid"`
	}{true, j.cmd.Process.Pid})
	go j.feed()
	gone := make(chan struct{})
	go func() {
		defer close(gone)
		if started == nil {
			j.obey(c)
		}
		j.hangup()
	}()

	var pumps sync.WaitGroup
	for i, f := range j.outs {
		pumps.Go(func() { j.drain(byte(frameStdout+i), f) })
	}
	j.cmd.Wait()
	j.ended = time.Now()
	j.exited.Store(true)
	for _, f := range j.outs {
		f.SetReadDeadline(time.Now().Add(afterExit))
	}
	pumps.Wait()
	j.input.end()
	j.stdin.Close()
	closeAll(j.outs)
	var end [frameHeader + 5]byte
	code, signal := exitCode(j.cmd.ProcessState)
	binary.LittleEndian.PutUint32(end[frameHeader:], uint32(code))
	end[frameHeader+4] = signal
	j.out.send(frameExit, end[:], 5)
	// 앱이 끝 틀을 읽고 닫을 때까지 obey 가 남은 입력을 비운다 (finish 의 설명)
	c.CloseWrite()
	c.SetReadDeadline(time.Now().Add(linger))
	<-gone
	return nil
}

func closeAll(files []*os.File) {
	for _, f := range files {
		f.Close()
	}
}

// drain 은 프로그램의 출력 하나를 앱으로 보낸다. 앱이 느리면 여기서 막히고, 그러면 프로그램도 쓰다가 막힌다 (파이프와 같다).
func (j *job) drain(kind byte, f *os.File) {
	raw, err := f.SyscallConn()
	if err != nil {
		return
	}
	buf := make([]byte, frameHeader+maxFrame)
	gone := false
	late := 0         // 끝난 뒤에 읽은 양
	caughtUp := false // 띄운 프로그램이 쓴 것은 모두 읽었다. 앱이 느려 오래 막혔더라도 이 전에는 그만두지 않는다
	for {
		last := j.exited.Load()
		if last {
			if gone || caughtUp && time.Since(j.ended) > afterExitMax {
				return // 파이프가 닫히므로 계속 쓰는 자식은 SIGPIPE 를 받는다
			}
			f.SetReadDeadline(time.Now().Add(afterExit))
		}
		n, empty, err := readOnce(raw, buf[frameHeader:])
		if last {
			late += max(n, 0)
			caughtUp = caughtUp || empty || late >= maxPending
		}
		if n > 0 {
			// 앱이 끊었어도 읽어서 버린다. 파이프를 닫으면 SIGHUP 을 받아 정리하던 프로그램이 글 한 줄 쓰다가 SIGPIPE 로 죽는다
			gone = gone || j.out.send(kind, buf, n) != nil
			continue
		}
		if os.IsTimeout(err) && !last {
			continue
		}
		return // 끝(EOF, pty 는 EIO), 닫힘, 끝난 뒤 조용함
	}
}

// readOnce 는 한 번 읽는다. empty 는 처음에 읽을 것이 없어 기다렸다는 뜻이다.
func readOnce(raw syscall.RawConn, b []byte) (n int, empty bool, err error) {
	wait := raw.Read(func(fd uintptr) bool {
		for {
			if n, err = syscall.Read(int(fd), b); err != syscall.EINTR {
				break
			}
		}
		empty = empty || err == syscall.EAGAIN
		return err != syscall.EAGAIN
	})
	if wait != nil {
		return 0, empty, wait
	}
	return n, empty, err
}

// obey 는 앱이 보내는 틀을 따른다. 앱이 끊거나 약속을 어기면 돌아온다.
func (j *job) obey(c *conn) {
	buf := make([]byte, maxFrame)
	for {
		kind, body, err := readFrame(c, buf)
		if err != nil {
			if err != io.EOF && !j.exited.Load() {
				log.Printf("pid %d: %v", j.cmd.Process.Pid, err)
			}
			return
		}
		switch {
		case kind == frameStdin:
			if !j.input.add(body) {
				log.Printf("pid %d: input beyond the window", j.cmd.Process.Pid)
				return
			}
		case kind == frameEnd:
			j.input.end()
		case kind == frameSize && len(body) == 8:
			if j.pty != nil {
				w := winsize{cols: binary.LittleEndian.Uint16(body), rows: binary.LittleEndian.Uint16(body[2:]),
					xpixel: binary.LittleEndian.Uint16(body[4:]), ypixel: binary.LittleEndian.Uint16(body[6:])}
				ioctl(j.pty, syscall.TIOCSWINSZ, &w)
			}
		case kind == frameSignal && len(body) >= 1:
			j.signal(syscall.Signal(body[0]), len(body) > 1 && body[1] == 1)
		}
		// 모르는 틀은 넘긴다
	}
}

// signal 은 앞쪽 프로세스 그룹에 신호를 보낸다. leader 면 pty 에서도 처음 띄운 프로그램의 그룹에.
func (j *job) signal(s syscall.Signal, leader bool) {
	if j.exited.Load() {
		return
	}
	group := int32(j.cmd.Process.Pid) // Setsid 라 그룹 번호가 pid 와 같다
	if j.pty != nil && !leader {
		var front int32
		if ioctl(j.pty, syscall.TIOCGPGRP, &front) == nil && front > 0 {
			group = front
		}
	}
	syscall.Kill(-int(group), s)
}

// hangup 은 앱이 연결을 끊었을 때다. 터미널 창을 닫은 것과 같다.
func (j *job) hangup() {
	j.input.end()
	if j.pty != nil {
		j.pty.Close() // 앞쪽 그룹과 셸에 커널이 SIGHUP 을 보낸다
		return
	}
	j.signal(syscall.SIGHUP, true)
	j.signal(syscall.SIGCONT, true) // 멈춘 것도 신호를 받게
}

// feed 는 받아 둔 입력을 프로그램에 쓰고, 쓴 만큼 앱에 돌려준다(frameWindow).
func (j *job) feed() {
	owed := 0
	broken := false
	for {
		b := j.input.next()
		if b == nil {
			// 입력이 끝났다. pty 에는 "입력 끝" 이 없으므로 그대로 둔다: 앱이 원하면 Ctrl+D(0x04)를 스스로 보낸다
			if j.pty == nil {
				j.stdin.Close()
			}
			return
		}
		if !broken {
			_, err := j.stdin.Write(b)
			// 입력을 닫은 프로그램이다. 뒤따르는 것은 버리되 앱의 쓰기가 막히지 않게 돌려준다
			broken = err != nil
		}
		// 글자 하나마다 답하지 않는다. 앱은 창이 다 찼을 때만 기다리므로 4분의 1씩이면 멎지 않는다
		if owed += len(b); owed >= stdinWindow/4 {
			j.input.giveBack(owed)
			if j.out.number(frameWindow, uint32(owed)) != nil {
				return
			}
			owed = 0
		}
	}
}

// inputQueue 는 프로그램이 아직 읽지 않은 입력이다. 앱이 창(stdinWindow)을 지키므로 그보다 커지지 않는다.
type inputQueue struct {
	mu     sync.Mutex
	change sync.Cond
	data   []byte
	held   int // 앱에서 받고 아직 돌려주지 않은 양. 앱이 세는 것과 같다
	ended  bool
}

func newInputQueue() *inputQueue {
	q := &inputQueue{}
	q.change.L = &q.mu
	return q
}

// add 는 앱의 입력을 받는다. 창을 넘겼으면 false.
func (q *inputQueue) add(b []byte) bool {
	q.mu.Lock()
	defer q.mu.Unlock()
	if q.ended {
		return true
	}
	if q.held += len(b); q.held > stdinWindow {
		return false
	}
	q.data = append(q.data, b...)
	q.change.Broadcast()
	return true
}

func (q *inputQueue) giveBack(n int) {
	q.mu.Lock()
	q.held -= n
	q.mu.Unlock()
}

// end 뒤의 입력은 버린다. 이미 받은 것은 next 가 마저 준다.
func (q *inputQueue) end() {
	q.mu.Lock()
	q.ended = true
	q.change.Broadcast()
	q.mu.Unlock()
}

// next 는 쌓인 입력을 모두 가져온다. 없으면 기다리고, 입력이 끝났으면 nil.
func (q *inputQueue) next() []byte {
	q.mu.Lock()
	defer q.mu.Unlock()
	for len(q.data) == 0 && !q.ended {
		q.change.Wait()
	}
	b := q.data
	q.data = nil
	return b
}

// baseEnv 는 로그인한 것과 비슷한 환경이다. 데스크탑 세션의 변수(WAYLAND_DISPLAY 등)는 없다: 그것이 필요하면
// systemd-run --user 로 띄운다.
func baseEnv(a *account, pty bool) map[string]string {
	env := map[string]string{"HOME": a.home, "USER": a.name, "LOGNAME": a.name, "SHELL": a.shell, "PATH": guestPath, "LANG": systemLang()}
	if pty {
		env["TERM"], env["COLORTERM"] = "xterm-256color", "truecolor"
	}
	if dir := a.runtimeDir(); isDir(dir) == nil {
		env["XDG_RUNTIME_DIR"] = dir
		if _, err := os.Stat(dir + "/bus"); err == nil {
			env["DBUS_SESSION_BUS_ADDRESS"] = "unix:path=" + dir + "/bus"
		}
	}
	return env
}

// 사용자의 systemd 가 뜨기를 기다리는 한도. 넘으면 그 환경 없이 터미널을 연다
const userSystemdWait = 10 * time.Second

// startUserSystemd 는 ssh 로 로그인할 때처럼 사용자의 systemd 와 버스가 떠 있게 한다. 켜질 때 스스로 뜨지만(vm/system 의 linger),
// 그보다 먼저 연 터미널이나 데스크탑을 끈 뒤에 연 터미널에서는 없을 수 있다.
func startUserSystemd(a *account) {
	if a.uid < 1000 || os.Geteuid() != 0 || isDir("/run/systemd/system") != nil {
		return
	}
	// 소켓 파일만으로는 모른다: 사용자의 systemd 가 내려가도 남아 있을 수 있다
	if c, err := net.Dial("unix", a.runtimeDir()+"/bus"); err == nil {
		c.Close()
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), userSystemdWait)
	defer cancel()
	if out, err := exec.CommandContext(ctx, "systemctl", "start", "user@"+strconv.Itoa(int(a.uid))+".service").CombinedOutput(); err != nil {
		log.Printf("systemctl start user@%d: %v %s", a.uid, err, out)
	}
}

func systemLang() string {
	f, err := os.Open("/etc/default/locale")
	if err == nil {
		defer f.Close()
		for s := bufio.NewScanner(f); s.Scan(); {
			if v, ok := strings.CutPrefix(s.Text(), "LANG="); ok {
				return strings.Trim(v, `"'`)
			}
		}
	}
	return "C.UTF-8"
}

func isDir(path string) error {
	st, err := os.Stat(path)
	if err != nil {
		return err
	}
	if !st.IsDir() {
		return failf("not-directory", "%s", path)
	}
	return nil
}

// lookProgram 은 돌릴 사용자의 PATH 와 권한으로 프로그램을 찾는다 (relay 의 것이 아니라).
func lookProgram(a *account, name, path, cwd string) (found string, err error) {
	runnable := func(p string) error {
		if !filepath.IsAbs(p) {
			p = filepath.Join(cwd, p)
		}
		st, err := os.Stat(p)
		if err != nil {
			return err
		}
		if st.IsDir() {
			return failf("is-directory", "%s", p)
		}
		return syscall.Access(p, 1) // X_OK
	}
	err = a.do(func() error {
		if strings.Contains(name, "/") {
			found = name
			return runnable(name)
		}
		for _, dir := range filepath.SplitList(path) {
			if found = filepath.Join(dir, name); runnable(found) == nil {
				return nil
			}
		}
		return failf("not-found", "%s: command not found", name)
	})
	return found, err
}

// exitCode 의 code 는 셸과 같은 셈이다: 신호로 죽었으면 128 + 신호 번호. 스스로 130 으로 끝난 것과 가르게 신호도 따로 준다.
func exitCode(s *os.ProcessState) (code int, signal byte) {
	if w := s.Sys().(syscall.WaitStatus); w.Signaled() {
		return 128 + int(w.Signal()), byte(w.Signal())
	}
	return s.ExitCode(), 0
}
