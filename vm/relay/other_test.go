package main

import (
	"bytes"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"reflect"
	"slices"
	"strings"
	"sync"
	"syscall"
	"testing"
	"time"
)

type wire struct {
	Frames []struct {
		Name, Body, Hex string
		Kind            byte
	}
	Input []struct {
		Name, Hex string
		Op, Slot  byte
		Code      uint16
		X, Y      int32
	}
	Heads []struct {
		Name string
		Line json.RawMessage
	}
	Replies []struct {
		Name string
		Line json.RawMessage
	}
	Control map[string]json.RawMessage
}

func samples(t *testing.T) wire {
	b, err := os.ReadFile("testdata/wire.json")
	if err != nil {
		t.Fatal(err)
	}
	var w wire
	if err := json.Unmarshal(b, &w); err != nil {
		t.Fatal(err)
	}
	return w
}

func unhex(t *testing.T, s string) []byte {
	b, err := hex.DecodeString(s)
	if err != nil {
		t.Fatal(err)
	}
	return b
}

func sameJSON(t *testing.T, name string, got any, want json.RawMessage) {
	t.Helper()
	b, _ := json.Marshal(got)
	var g, w any
	json.Unmarshal(b, &g)
	json.Unmarshal(want, &w)
	if !reflect.DeepEqual(g, w) {
		t.Errorf("%s: %s, want %s", name, b, want)
	}
}

// 본보기의 머리를 우리 형이 빠짐없이 아는지: 칸 이름이 하나라도 다르면 실패한다.
func TestSampleLines(t *testing.T) {
	w := samples(t)
	for _, h := range w.Heads {
		var o struct {
			Open   string
			Serve  []string
			Path   string
			Port   int
			Host   string
			User   string
			Framed bool
		}
		if err := json.Unmarshal(h.Line, &o); err != nil {
			t.Fatal(err)
		}
		if o.Open == "" && len(o.Serve) == 0 || o.Open != "" && openers[o.Open] == nil {
			t.Errorf("%s: unknown %s", h.Name, h.Line)
		}
		strict := func(into any) {
			d := json.NewDecoder(bytes.NewReader(h.Line))
			d.DisallowUnknownFields()
			if err := d.Decode(into); err != nil {
				t.Errorf("%s: %v", h.Name, err)
			}
		}
		switch o.Open {
		case "run", "pty":
			strict(&struct {
				Open string
				runHead
			}{})
		case "file":
			strict(&struct {
				Open string
				fileHead
			}{})
		case "net":
			strict(&struct {
				Open string
				netMode
			}{})
		}
	}
	replies := map[string]any{
		"ok":      okLine{true},
		"started": object{"ok": true, "pid": 812},
		"failure": failure(0, failf("not-found", "nope: command not found")),
		"call":    callLine{"pocketop", 1000, 4321},
	}
	for _, r := range w.Replies {
		sameJSON(t, r.Name, replies[r.Name], r.Line)
	}
	sameJSON(t, "failure", failure(8, failf("unknown", "do %q", "dance")), w.Control["failure"])
	var hello helloLine
	hello.Hello.Proto, hello.Hello.Relay, hello.Hello.Kernel, hello.Hello.Boot = protocol, "abc1234", "6.12.0", "00000000-0000-0000-0000-000000000000"
	hello.Hello.Ubuntu = true
	sameJSON(t, "hello", hello, w.Control["relay_hello"])
}

func TestSocket(t *testing.T) {
	b := newBench(t)
	path := filepath.Join(b.runDir, "echo")
	l, err := net.Listen("unix", path)
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	go func() {
		for {
			g, err := l.Accept()
			if err != nil {
				return
			}
			go func() { io.Copy(g, g); g.Close() }()
		}
	}()
	a := b.opened(object{"open": "socket", "path": path})
	a.Write([]byte("hello"))
	got := make([]byte, 5)
	if _, err := io.ReadFull(a, got); err != nil || string(got) != "hello" {
		t.Fatalf("%q %v", got, err)
	}
	a.Close()
	// framed: 앱이 보내기를 끝냈다고 말할 수 있고, 그 뒤에도 받는다
	a = b.opened(object{"open": "socket", "path": path, "framed": true})
	big := bytes.Repeat([]byte("0123456789"), 100_000)
	go func() {
		for chunk := range slices.Chunk(big, 60000) {
			a.send(frameStdin, chunk)
		}
		a.send(frameEnd, nil)
	}()
	var out bytes.Buffer
	buf := make([]byte, maxFrame)
	for {
		kind, body, err := readFrame(a, buf)
		if err != nil {
			t.Fatal(err)
		}
		if kind == frameEnd {
			break
		}
		out.Write(body)
	}
	if !bytes.Equal(out.Bytes(), big) {
		t.Fatalf("%d bytes", out.Len())
	}
	a.Close()

	if _, r := b.open(object{"open": "socket", "path": "/no/such.sock"}); r["error"] != "not-found" {
		t.Error(r)
	}
	l.Close()
	os.WriteFile(path, nil, 0o600)
	if _, r := b.open(object{"open": "socket", "path": path}); r["error"] != "refused" {
		t.Error(r)
	}
	eventually(t, "no jobs left", func() bool { return b.jobs.Load() == 0 })
}

// 앱이 버린 연결은 조용한 게스트 서버에서도 놓인다.
func TestSocketLetsGo(t *testing.T) {
	b := newBench(t)
	l, _ := net.Listen("tcp6", "[::1]:0") // IPv6 로만 듣는 서버도 host 없이 닿는다
	if l == nil {
		t.Skip("IPv6 가 없다")
	}
	defer l.Close()
	closed := make(chan string, 1)
	go func() {
		g, err := l.Accept()
		if err != nil {
			return
		}
		all, _ := io.ReadAll(g)
		closed <- string(all)
		g.Close()
	}()
	a := b.opened(object{"open": "tcp", "port": l.Addr().(*net.TCPAddr).Port})
	a.Write([]byte("bye"))
	a.Close()
	select {
	case got := <-closed:
		if got != "bye" {
			t.Fatalf("%q", got)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("still open")
	}
	eventually(t, "no jobs left", func() bool { return b.jobs.Load() == 0 })
}

// 밖의 기계마다 다른 주소로 보인다. IPv6 로만 듣는 서버에도 닿고, 이 기계 밖의 주소는 받지 않는다.
func TestTCPFrom(t *testing.T) {
	b := newBench(t)
	l, _ := net.Listen("tcp4", "127.0.0.1:0")
	defer l.Close()
	seen := func(l net.Listener) string {
		c, err := l.Accept()
		if err != nil {
			return err.Error()
		}
		defer c.Close()
		return c.RemoteAddr().(*net.TCPAddr).IP.String()
	}
	head := object{"open": "tcp", "port": l.Addr().(*net.TCPAddr).Port, "from": "127.4.5.6"}
	b.opened(head)
	if got := seen(l); got != "127.4.5.6" {
		t.Errorf("seen as %s", got)
	}
	for _, from := range []string{"192.0.2.1", "::1", "localhost"} {
		head["from"] = from
		if _, r := b.open(head); r["error"] != "bad-request" {
			t.Errorf("from %s: %v", from, r)
		}
	}
	six, _ := net.Listen("tcp6", "[::1]:0")
	if six == nil {
		t.Skip("IPv6 가 없다")
	}
	defer six.Close()
	b.opened(object{"open": "tcp", "port": six.Addr().(*net.TCPAddr).Port, "from": "127.4.5.6"})
	if got := seen(six); got != "::1" {
		t.Errorf("over IPv6 seen as %s", got)
	}
}

// 요청을 다 읽지 않고 답부터 주고 닫는 서버의 답이 앱에 닿는다.
func TestAnswerBeforeReadingAll(t *testing.T) {
	b := newBench(t)
	path := filepath.Join(b.runDir, "rude")
	l, _ := net.Listen("unix", path)
	defer l.Close()
	go func() {
		g, err := l.Accept()
		if err != nil {
			return
		}
		g.Write([]byte("413 too large"))
		g.Close()
	}()
	a := b.opened(object{"open": "socket", "path": path})
	go func() {
		for range 100 {
			if _, err := a.Write(make([]byte, 10000)); err != nil {
				return
			}
			time.Sleep(time.Millisecond)
		}
	}()
	got, _ := io.ReadAll(a)
	if string(got) != "413 too large" {
		t.Fatalf("%q", got)
	}
}

func TestFiles(t *testing.T) {
	b := newBench(t)
	dir := t.TempDir()
	path := filepath.Join(dir, "a", "b", "파일.txt")
	put := func(head object, body string) (object, object) {
		head["open"], head["do"], head["path"] = "file", "put", path
		a, r := b.open(head)
		if r["ok"] != true {
			return r, nil
		}
		if _, sized := head["size"]; sized {
			a.Write([]byte(body))
		} else {
			a.send(frameStdin, []byte(body))
			a.send(frameEnd, nil)
		}
		return r, a.reply()
	}
	if r, _ := put(object{"size": 3}, "abc"); r["error"] != "not-found" {
		t.Fatal(r)
	}
	if _, r := put(object{"size": 3, "parents": true, "mode": "0600"}, "abc"); r["ok"] != true || r["size"] != 3.0 {
		t.Fatal(r)
	}
	// 모드를 말하지 않으면 있던 것을 지킨다. 크기를 모르면 틀로
	if _, r := put(object{}, "0123456789"); r["ok"] != true || r["size"] != 10.0 {
		t.Fatal(r)
	}
	a, r := b.open(object{"open": "file", "do": "stat", "path": path})
	if r["type"] != "file" || r["size"] != 10.0 || r["mode"] != "0600" {
		t.Fatal(r)
	}
	a, r = b.open(object{"open": "file", "do": "get", "path": path, "offset": 2, "length": 5})
	got, _ := io.ReadAll(a)
	if r["size"] != 5.0 || string(got) != "23456" {
		t.Fatalf("%v %q", r, got)
	}
	a, r = b.open(object{"open": "file", "do": "get", "path": path, "offset": 100})
	if got, _ = io.ReadAll(a); r["size"] != 0.0 || len(got) != 0 {
		t.Fatalf("%v %q", r, got)
	}
	// 크기가 0 이라고 하는 커널의 파일
	a, r = b.open(object{"open": "file", "do": "get", "path": "/proc/version"})
	if got, _ = io.ReadAll(a); len(got) == 0 || r["size"] != float64(len(got)) {
		t.Fatalf("%v %q", r, got)
	}

	// 가운데에 끊긴 쓰기: 있던 것이 그대로이고 쓰다 만 것이 남지 않는다
	a = b.opened(object{"open": "file", "do": "put", "path": path, "size": 1000})
	a.Write([]byte("half"))
	a.Close()
	a = b.opened(object{"open": "file", "do": "put", "path": path})
	a.send(frameStdin, []byte("half"))
	a.Close()
	eventually(t, "no jobs left", func() bool { return b.jobs.Load() == 0 })
	if now, _ := os.ReadFile(path); string(now) != "0123456789" {
		t.Fatalf("%q", now)
	}
	if left, _ := os.ReadDir(filepath.Dir(path)); len(left) != 1 {
		t.Fatal(left)
	}

	// 링크를 고치면 가리키는 파일이 바뀌고 링크는 남는다
	link := filepath.Join(dir, "link")
	os.Symlink(path, link)
	os.Symlink("nowhere", filepath.Join(dir, "broken"))
	os.WriteFile(filepath.Join(dir, "\xff\xfe"), nil, 0o644)
	a = b.opened(object{"open": "file", "do": "put", "path": link, "size": 1})
	a.Write([]byte("L"))
	if r = a.reply(); r["ok"] != true {
		t.Fatal(r)
	}
	if now, _ := os.ReadFile(path); string(now) != "L" {
		t.Fatalf("%q", now)
	}
	_, r = b.open(object{"open": "file", "do": "list", "path": dir})
	seen := map[string]object{}
	for _, e := range r["entries"].([]any) {
		e := e.(object)
		name, _ := e["name"].(string)
		seen[name] = e
	}
	if len(seen) != 4 || seen["link"]["real_type"] != "file" || seen["link"]["target"] != path || seen["broken"]["real_type"] != nil ||
		seen["a"]["type"] != "dir" || seen[""]["name64"] != "//4=" {
		t.Fatal(r)
	}
	if _, r = b.open(object{"open": "file", "do": "stat", "path64": "//4="}); r["error"] != "bad-request" {
		t.Fatal(r)
	}

	for _, c := range []struct {
		head object
		code string
	}{
		{object{"do": "get", "path": dir}, "is-directory"},
		{object{"do": "get", "path": "/dev/null"}, "not-regular"},
		{object{"do": "get", "path": "relative"}, "bad-request"},
		{object{"do": "put", "path": dir, "size": 1}, "is-directory"},
		{object{"do": "put", "path": path, "size": 1, "mode": "rw"}, "bad-request"},
		{object{"do": "list", "path": path}, "not-directory"},
		{object{"do": "burn", "path": path}, "unknown"},
	} {
		c.head["open"] = "file"
		if _, r := b.open(c.head); r["error"] != c.code {
			t.Errorf("%v → %v, want %s", c.head, r, c.code)
		}
	}
}

// 게스트가 앱을 부른다: 이름마다 가고, 빈 연결이 채워지며, 바이트가 양쪽으로 흐른다.
func TestCalls(t *testing.T) {
	b := newBench(t)
	var wg sync.WaitGroup
	park := func(answer string, names ...string) *app {
		a := b.dial(portCall)
		a.writeLine(object{"serve": names})
		wg.Go(func() {
			line, err := a.readLine(1000)
			if err != nil {
				return
			}
			var call callLine
			json.Unmarshal(line, &call)
			if !slices.Contains(names, call.Name) || call.UID != uint32(os.Getuid()) || call.Pid != int32(os.Getpid()) {
				t.Errorf("%s for %v", line, names)
			}
			ask, _ := a.readLine(1000)
			fmt.Fprintf(a, "%s %s\n", answer, ask)
			a.Close()
		})
		return a
	}
	call := func(name, ask string) string {
		g, err := net.Dial("unix", filepath.Join(b.runDir, name+".sock"))
		if err != nil {
			t.Fatal(err)
		}
		defer g.Close()
		fmt.Fprintf(g, "%s\n", ask)
		all, _ := io.ReadAll(g)
		return string(all)
	}
	park("main", "command", "open")
	park("gpu", "clip")
	eventually(t, "parked", func() bool { s := b.calls.spare(); return s["command"] == 1 && s["clip"] == 1 })
	if got := call("clip", "a"); got != "gpu a\n" {
		t.Fatalf("%q", got)
	}
	if got := call("open", "b"); got != "main b\n" {
		t.Fatalf("%q", got)
	}
	// 빈 연결이 없으면 앱이 채울 때까지 기다린다
	go func() { time.Sleep(200 * time.Millisecond); park("late", "command") }()
	if got := call("command", "c"); got != "late c\n" {
		t.Fatalf("%q", got)
	}
	// 앱이 죽어 끊긴 빈 연결은 부름에 쓰이지 않는다
	dead := park("dead", "command")
	eventually(t, "parked", func() bool { return b.calls.spare()["command"] == 1 })
	dead.Close()
	eventually(t, "gone", func() bool { return b.calls.spare()["command"] == 0 })
	park("alive", "command")
	if got := call("command", "d"); got != "alive d\n" {
		t.Fatalf("%q", got)
	}
	// 동시에 여럿
	for i := range 32 {
		wg.Go(func() {
			if got := call("command", fmt.Sprint(i)); got != fmt.Sprintf("many %d\n", i) {
				t.Errorf("%q", got)
			}
		})
		park("many", "command")
	}
	wg.Wait()

	// framed: 앱이 보내기를 끝낸 뒤에도 게스트의 말을 듣는다
	f := b.dial(portCall)
	f.writeLine(object{"serve": []string{"clip"}, "framed": true})
	eventually(t, "parked", func() bool { return b.calls.spare()["clip"] == 1 })
	g, err := net.Dial("unix", filepath.Join(b.runDir, "clip.sock"))
	if err != nil {
		t.Fatal(err)
	}
	f.readLine(1000)
	f.send(frameStdin, []byte("bye"))
	f.send(frameEnd, nil)
	if all, _ := io.ReadAll(g); string(all) != "bye" {
		t.Fatalf("%q", all)
	}
	g.Write([]byte("later"))
	g.Close()
	buf := make([]byte, maxFrame)
	if kind, body, err := readFrame(f, buf); kind != frameStdout || string(body) != "later" {
		t.Fatalf("%d %q %v", kind, body, err)
	}
	if kind, _, err := readFrame(f, buf); kind != frameEnd {
		t.Fatalf("%d %v", kind, err)
	}
	f.Close()

	for _, bad := range []object{{"serve": []string{}}, {"serve": []string{"../x"}}, {"serve": []string{"relay"}}} {
		a := b.dial(portCall)
		a.writeLine(bad)
		if r := a.reply(); r["error"] != "bad-request" {
			t.Errorf("%v → %v", bad, r)
		}
	}
}

// 앱이 말없이 붙잡고 있는 이름이면 게스트는 정한 때까지만 기다린다.
func TestCallWithoutApp(t *testing.T) {
	b := newBench(t)
	b.calls.listen([]string{"camera"})
	g, _ := net.Dial("unix", filepath.Join(b.runDir, "camera.sock"))
	start := time.Now()
	all, _ := io.ReadAll(g)
	if took := time.Since(start); len(all) != 0 || took < callWait-100*time.Millisecond || took > callWait+2*time.Second {
		t.Fatalf("%q in %v", all, took)
	}
}

func (b *bench) control(proto int) *app {
	a := b.dial(portControl)
	a.writeLine(object{"hello": object{"proto": proto, "app": "test"}})
	if h := a.reply()["hello"].(object); h["proto"] != 1.0 {
		b.t.Fatal(h)
	}
	return a
}

func (a *app) ask(q object) object {
	a.writeLine(q)
	for {
		if r := a.reply(); r["id"] != nil {
			return r
		}
	}
}

func TestControl(t *testing.T) {
	b := newBench(t)
	b.events.publish([]byte(`{"event":"boot","phase":"ready"}`), rootUID)
	a := b.control(1)
	if e := a.reply(); e["event"] != "boot" || e["phase"] != "ready" {
		t.Fatal(e)
	}
	r := a.ask(object{"id": 1, "do": "status"})
	if r["ok"] != true || r["up_ms"].(float64) <= 0 || r["mem_total_kb"].(float64) <= 0 || len(r["disks"].([]any)) == 0 || len(r["events"].([]any)) != 1 {
		t.Fatal(r)
	}
	if r = a.ask(object{"id": 2, "do": "dance"}); r["error"] != "unknown" || r["id"] != 2.0 {
		t.Fatal(r)
	}
	// 바쁜 기계에서는 요청이 늦게 닿아 정말로 맞추려 든다. root 가 아니면 거절된다
	if r = a.ask(object{"id": 3, "do": "time", "ms": time.Now().UnixMilli()}); r["set"] != false && r["error"] != "denied" {
		t.Fatal(r)
	}
	if r = a.ask(object{"id": 3, "do": "time"}); r["error"] != "bad-request" {
		t.Fatal(r)
	}
	if r = a.ask(object{"id": 4, "do": "mount", "path": "x"}); r["error"] != "bad-request" {
		t.Fatal(r)
	}
	// 시험이 도는 곳의 뿌리가 진짜 디스크일 수 있어 붙여 보지는 않는다
	for m, want := range map[mounted]bool{
		{"ext4", "/dev/root"}: true, {"ext4", "/dev/vda"}: true, {"rootfs", "rootfs"}: false, {"rootfs", "none"}: false,
		{"tmpfs", "tmpfs"}: false, {"overlay", "overlay"}: false, {"9p", "phone"}: false, {}: false,
	} {
		if ubuntuRoot(m) != want {
			t.Errorf("%v: %v", m, !want)
		}
	}
	if r = a.ask(object{"id": 5, "do": "unmount", "path": "/"}); r["error"] != "bad-request" {
		t.Fatal(r)
	}
	a.Write([]byte("not json\n"))
	if r = a.reply(); r["error"] != "bad-request" {
		t.Fatal(r)
	}
	// 새 연결이 오면 앞의 것은 끊기고, 지금의 상태를 다시 받는다
	n := b.control(1)
	if _, err := a.readLine(1000); err == nil {
		t.Fatal("the old one is still open")
	}
	if e := n.reply(); e["event"] != "boot" {
		t.Fatal(e)
	}
	if r = n.ask(object{"id": 1, "do": "poweroff"}); r["ok"] != true {
		t.Fatal(r)
	}
	if force := <-b.off; force {
		t.Fatal("forced")
	}
}

// 폰이 붙기 전에 막아 두는 것의 답. 커널이 받는지는 vm/phonefiles 의 QEMU 시험이 본다.
func TestAnswerMount(t *testing.T) {
	ours, kernels, err := socketPair()
	if err != nil {
		t.Fatal(err)
	}
	defer kernels.Close()
	// 답도 끊김도 없으면 진짜에서는 mount 가 끝나지 않는다. 여기서는 EOF 가 아닌 오류로 끝난다
	if err := syscall.SetsockoptTimeval(int(kernels.Fd()), syscall.SOL_SOCKET, syscall.SO_RCVTIMEO, &syscall.Timeval{Sec: 5}); err != nil {
		t.Fatal(err)
	}
	go answerMount(ours)
	for _, q := range []struct{ kind, body, size int }{{100, 14, 7 + 14}, {104, 20, 7 + 13}, {24, 12, 7 + 153}} {
		kernels.Write(append([]byte{byte(7 + q.body), 0, 0, 0, byte(q.kind), 9, 1}, make([]byte, q.body)...))
		b := make([]byte, q.size)
		if _, err := io.ReadFull(kernels, b); err != nil || int(b[0]) != q.size || int(b[4]) != q.kind+1 || b[5] != 9 || b[6] != 1 {
			t.Fatal(q, b, err)
		}
	}
	kernels.Write([]byte{11, 0, 0, 0, 30, 1, 0, 0, 0, 0, 0}) // Txattrwalk: 우리가 모르는 물음
	if n, err := kernels.Read(make([]byte, 1)); err != io.EOF {
		t.Fatal(n, err)
	}
}

// 사람이 /mnt/phone 을 링크로 바꿔 두었으면 가리키는 폴더를 건드리지 않는다.
func TestClosePhoneLeavesALinkAlone(t *testing.T) {
	theirs, link := t.TempDir(), filepath.Join(t.TempDir(), "phone")
	if err := os.Chmod(theirs, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(theirs, link); err != nil {
		t.Fatal(err)
	}
	if err := closePhone(link); err == nil {
		t.Error("closed a link")
	}
	if i, err := os.Stat(theirs); err != nil || i.Mode().Perm() != 0o755 {
		t.Error(i.Mode(), err)
	}
}

func TestControlOfAnotherProtocol(t *testing.T) {
	b := newBench(t)
	b.events.publish([]byte(`{"event":"boot"}`), rootUID)
	a := b.control(2)
	if r := a.ask(object{"id": 1, "do": "status"}); r["error"] != "protocol" {
		t.Fatal(r)
	}
	if r := a.ask(object{"id": 2, "do": "poweroff", "force": true}); r["ok"] != true {
		t.Fatal(r)
	}
	if force := <-b.off; !force {
		t.Fatal("not forced")
	}
}

// 읽지 않는 앱에게는 사건이 쌓이지 않고 마지막 것만 간다.
func TestEventsKeepOnlyTheLast(t *testing.T) {
	b := newBench(t)
	a := b.control(1)
	a.ask(object{"id": 1, "do": "sync"})
	pad := strings.Repeat("x", 30000)
	for i := range 300 { // 9MB. 다 쌓으면 소켓에 들어가지 않는다
		if err := b.events.publish(fmt.Appendf(nil, `{"event":"install","step":%d,"pad":"%s"}`, i, pad), rootUID); err != nil {
			t.Fatal(err)
		}
	}
	count := 0
	for {
		e := a.reply()
		count++
		if e["step"] == 299.0 {
			break
		}
	}
	if count >= 300 {
		t.Fatalf("%d events", count)
	}
}

func TestEventCommand(t *testing.T) {
	b := newBench(t)
	if err := sendEvent(b.runDir, []string{"install", "step=3", "name=apt 받기", "ok=true"}); err != nil {
		t.Fatal(err)
	}
	if got := string(b.events.all()[0]); got != `{"event":"install","name":"apt 받기","ok":true,"step":3}` {
		t.Fatal(got)
	}
	if err := sendEvent(b.runDir, []string{"Bad Name"}); err == nil {
		t.Fatal("accepted")
	}
}

// 이름을 쏟아 내는 프로그램이 있어도 root 의 사건은 들어가고, 남의 것이나 relay 의 것을 바꾸지 못한다.
func TestEventNamesCannotBeUsedUp(t *testing.T) {
	const person = 1000
	b := newBench(t)
	say := func(uid uint32, name, state string) error {
		return b.events.publish(fmt.Appendf(nil, `{"event":"%s","state":"%s"}`, name, state), uid)
	}
	if err := say(rootUID, "install", "running"); err != nil {
		t.Fatal(err)
	}
	for i := range maxEventNames + 10 {
		if err := say(person, fmt.Sprintf("x%d", i), "on"); err != nil {
			t.Fatal(i, err)
		}
	}
	if err := say(rootUID, "boot", "up"); err != nil {
		t.Fatal(err)
	}
	if n := len(b.events.all()); n != maxEventNames || !b.heard("install") || !b.heard("boot") || b.heard("x0") {
		t.Fatal(n, b.heard("install"), b.heard("boot"), b.heard("x0"))
	}
	if files, _ := os.ReadDir(filepath.Join(b.runDir, "events")); len(files) != maxEventNames {
		t.Fatal(len(files), "files")
	}
	if err := say(person, "install", "done"); err == nil {
		t.Fatal("a user changed what root said")
	}
	if err := say(rootUID, "ports", "none"); err == nil {
		t.Fatal("a script changed the relay's own event")
	}
}

// flaky 는 처음 몇 번 받기에 실패한다 (fd 가 모자랄 때).
type flaky struct {
	net.Listener
	left int
}

func (f *flaky) Accept() (net.Conn, error) {
	if f.left > 0 {
		f.left--
		return nil, syscall.EMFILE
	}
	return f.Listener.Accept()
}

func TestEventsSurviveAFailedAccept(t *testing.T) {
	r := newRelay(t.TempDir(), newBench(t).defaultUser)
	l, err := listenUnix(filepath.Join(r.runDir, localSocket+".sock"))
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	go r.serveLocal(&flaky{l, 3})
	if err := sendEvent(r.runDir, []string{"boot", "state=up"}); err != nil {
		t.Fatal(err)
	}
}

// relay 가 멎어도 부팅 스크립트는 멎지 않는다.
func TestEventCommandGivesUp(t *testing.T) {
	defer func(d time.Duration) { eventWait = d }(eventWait)
	eventWait = 200 * time.Millisecond
	dir := t.TempDir()
	l, err := listenUnix(filepath.Join(dir, localSocket+".sock")) // 아무도 받지 않는다
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	start := time.Now()
	if err := sendEvent(dir, []string{"boot", "state=up"}); err == nil || time.Since(start) > 5*time.Second {
		t.Fatal(err, time.Since(start))
	}
}

func TestPorts(t *testing.T) {
	table := `  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 0100007F:0BB8 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 1 1
   1: 0100007F:0BB9 0100007F:0BB8 01 00000000:00000000 00:00000000 00000000  1000        0 1 1
   2: 00000000000000000000000001000000:1F90 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000     0        0 1 1`
	want := []port{{3000, "127.0.0.1", 1000}, {8080, "::1", 0}}
	if got := parsePorts(table); !slices.Equal(got, want) {
		t.Fatal(got)
	}
	b := newBench(t)
	a := b.control(1)
	if r := a.ask(object{"id": 1, "do": "ports", "watch": true}); r["ok"] != true {
		t.Fatal(r)
	}
	l, _ := net.Listen("tcp", "127.0.0.1:0")
	defer l.Close()
	num := float64(l.Addr().(*net.TCPAddr).Port)
	for {
		e := a.reply()
		if e["event"] == "ports" && slices.ContainsFunc(e["ports"].([]any), func(p any) bool { return p.(object)["port"] == num }) {
			break
		}
	}
	if r := a.ask(object{"id": 2, "do": "ports", "watch": false}); r["ok"] != true {
		t.Fatal(r)
	}
}

func (b *bench) heard(name string) bool {
	return slices.ContainsFunc(b.events.all(), func(e json.RawMessage) bool { return strings.Contains(string(e), `"event":"`+name+`"`) })
}

// 지켜보기는 켠 제어 연결의 것이다. 멈추면 옛 목록이 "지금의 상태" 로 남지 않는다.
func TestPortsWatchEndsWithItsControl(t *testing.T) {
	b := newBench(t)
	watching := func(id int) *app {
		a := b.control(1)
		a.ask(object{"id": id, "do": "ports", "watch": true})
		eventually(t, "ports", func() bool { return b.heard("ports") })
		return a
	}
	still := func(what string) {
		t.Helper()
		eventually(t, what, func() bool { return !b.heard("ports") })
		time.Sleep(portsEvery + 500*time.Millisecond)
		if b.heard("ports") {
			t.Fatal(what + ": still watching")
		}
	}
	a := watching(1)
	a.ask(object{"id": 2, "do": "ports", "watch": false})
	still("turned off")
	a.Close()
	watching(3).Close()
	still("disconnected")
	watching(4)
	c := b.control(1) // 앞의 것을 밀어낸다
	c.writeLine(object{"id": 5, "do": "status"})
	if r := c.reply(); r["id"] != 5.0 || len(r["events"].([]any)) != 0 {
		t.Fatalf("the first line is %v", r)
	}
	still("replaced")
}

// relay 가 죽었다 다시 떠도 스크립트가 한 번 말한 상태를 안다.
func TestEventsOutliveTheRelay(t *testing.T) {
	b := newBench(t)
	for _, args := range [][]string{{"desktop", "state=starting"}, {"desktop", "state=up"}, {"boot", "ok=true"}} {
		if err := sendEvent(b.runDir, args); err != nil {
			t.Fatal(err)
		}
	}
	b.control(1).ask(object{"id": 1, "do": "ports", "watch": true})
	eventually(t, "ports", func() bool { return b.heard("ports") })
	os.WriteFile(filepath.Join(b.runDir, "events", "broken"), []byte("{"), 0o600)
	again := newRelay(b.runDir, b.defaultUser)
	got := fmt.Sprintf("%s", again.events.all())
	if got != `[{"event":"boot","ok":true} {"event":"desktop","state":"up"}]` {
		t.Fatal(got)
	}
}

// journal 은 장치로 간 것을 적는다.
type journal struct{ lines []string }

func (j *journal) emit(dev int, kind, code uint16, value int32) {
	j.lines = append(j.lines, fmt.Sprintf("%d:%d/%#x=%d", dev, kind, code, value))
}
func (j *journal) flush() { j.lines = append(j.lines, "|") }

func record(op, slot byte, code uint16, x, y int32) (b [inputRecord]byte) {
	b[0], b[1], b[2], b[3] = op, slot, byte(code), byte(code>>8)
	for i := range 4 {
		b[4+i], b[8+i] = byte(x>>(8*i)), byte(y>>(8*i))
	}
	return
}

func TestInput(t *testing.T) {
	j := &journal{}
	in := newInput(j)
	expect := func(want string) {
		t.Helper()
		if got := strings.Join(j.lines, " "); got != want {
			t.Errorf("%s\nwant %s", got, want)
		}
		j.lines = nil
	}
	for _, s := range samples(t).Input {
		r := record(s.Op, s.Slot, s.Code, s.X, s.Y)
		if !bytes.Equal(r[:], unhex(t, s.Hex)) {
			t.Errorf("%s: % x", s.Name, r)
		}
		if !in.apply(r) {
			t.Errorf("%s refused", s.Name)
		}
	}
	expect("| 0:1/0x1e=1 1:3/0x0=65535 1:3/0x1=65535 1:2/0xb=-120 1:2/0x8=-1 " +
		"2:3/0x2f=1 2:3/0x39=0 2:3/0x35=100 2:3/0x36=200 2:1/0x14a=1 2:3/0x0=100 2:3/0x1=200 2:3/0x2f=1 2:3/0x39=-1 2:1/0x14a=0 0:1/0x1e=0 |")
	// 잘게 온 휠은 120 이 차야 한 칸
	in.apply(record(opWheel, 0, 0, 0, 50))
	in.apply(record(opWheel, 0, 0, 0, 80))
	expect("1:2/0xb=50 1:2/0xb=80 1:2/0x8=1")
	// 같은 키를 또 누르면 한 번만
	in.apply(record(opKey, 0, 30, 1, 0))
	in.apply(record(opKey, 0, 30, 1, 0))
	expect("0:1/0x1e=1")
	for _, bad := range [][inputRecord]byte{
		record(opKey, 0, 0, 1, 0), record(opKey, 0, btnLeft, 1, 0), record(opKey, 0, 30, 2, 0), record(opMove, 0, 0, -1, 0),
		record(opMove, 0, 0, 0, 65536), record(opButton, 0, 30, 1, 0), record(opTouch, 10, 0, 0, 0), record(opWheel, 0, 0, -1<<31, 0), record(99, 0, 0, 0, 0),
	} {
		if in.apply(bad) {
			t.Errorf("% x accepted", bad)
		}
	}
	expect("")
}

// 묶음의 끝이 오지 않아도 쌓이는 데 끝이 있고, 하나도 빠지지 않고 차례대로 간다.
func TestInputBatchIsBounded(t *testing.T) {
	u := &uinput{}
	f, err := os.Create(filepath.Join(t.TempDir(), "device"))
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	u.files[devPointer] = f
	in := newInput(u)
	const moves, most = 100000, 1000
	for i := range int32(moves) {
		if !in.apply(record(opMove, 0, 0, i%65536, 0)) {
			t.Fatal("refused")
		}
	}
	if n := cap(u.batch[devPointer]); n > most {
		t.Errorf("%d events are waiting", n)
	}
	in.apply(record(opSyn, 0, 0, 0, 0))
	raw, _ := os.ReadFile(f.Name())
	next, packet := int32(0), 0
	for b := raw; len(b) > 0; b = b[24:] {
		kind, code, value := binary.LittleEndian.Uint16(b[16:]), binary.LittleEndian.Uint16(b[18:]), int32(binary.LittleEndian.Uint32(b[20:]))
		packet++
		if kind == evSyn {
			packet = 0
		} else if code == absX {
			if value != next%65536 {
				t.Fatalf("x %d, want %d", value, next%65536)
			}
			next++
		}
		if packet > most {
			t.Fatal("a packet without an end")
		}
	}
	if next != moves || packet != 0 {
		t.Errorf("%d moves, %d events after the last end", next, packet)
	}
}

func TestInputConnection(t *testing.T) {
	j := &journal{}
	in := newInput(j)
	l, _ := net.Listen("tcp", "127.0.0.1:0")
	defer l.Close()
	go serve(netListener{l}, in.serve)
	dial := func() net.Conn {
		c, err := net.Dial("tcp", l.Addr().String())
		if err != nil {
			t.Fatal(err)
		}
		c.SetDeadline(time.Now().Add(5 * time.Second))
		var hello [inputRecord]byte
		if _, err := io.ReadFull(c, hello[:]); err != nil || hello != record(opPing, 0, inputFormat, 0, 0) {
			t.Fatalf("% x %v", hello, err)
		}
		return c
	}
	first := dial()
	key, ping := record(opKey, 0, 30, 1, 0), record(opPing, 0, 0, 7, 8)
	first.Write(append(key[:], ping[:]...))
	var got [inputRecord]byte
	if io.ReadFull(first, got[:]); got != ping {
		t.Fatalf("% x", got)
	}
	second := dial() // 앞의 것이 끊기고 눌린 키가 떼인다
	if _, err := first.Read(got[:]); err == nil {
		t.Fatal("the first is still open")
	}
	second.Write(ping[:])
	io.ReadFull(second, got[:])
	in.mu.Lock()
	defer in.mu.Unlock()
	if s := strings.Join(j.lines, " "); s != "| 0:1/0x1e=1 0:1/0x1e=0 | " && !strings.Contains(s, "0:1/0x1e=1 0:1/0x1e=0 |") {
		t.Fatal(s)
	}
}
