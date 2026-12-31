package main

import (
	"bytes"
	"encoding/json"
	"io"
	"log"
	"net"
	"os"
	"os/user"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestMain(m *testing.M) {
	if os.Getenv("RELAY_LOG") == "" {
		log.SetOutput(io.Discard)
	}
	os.Exit(m.Run())
}

// bench 는 이 프로세스 안에서 TCP 로 도는 relay 다. 일은 시험을 돌리는 사용자로 한다.
type bench struct {
	*relay
	t     *testing.T
	addrs map[uint32]string
	off   chan bool // 끄기가 불리면 force 값
}

func newBench(t *testing.T) *bench {
	t.Helper()
	me, err := user.Current()
	if err != nil {
		t.Fatal(err)
	}
	// 유닉스 소켓의 경로는 108바이트까지라 t.TempDir() 은 길 수 있다
	dir, err := os.MkdirTemp("", "relay")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.RemoveAll(dir) })
	b := &bench{relay: newRelay(dir, me.Username), t: t, addrs: map[uint32]string{}, off: make(chan bool, 1)}
	b.shutdown = func(force bool) { b.off <- force }
	err = b.start(func(port uint32) (listener, error) {
		l, err := net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			return nil, err
		}
		t.Cleanup(func() { l.Close() })
		b.addrs[port] = l.Addr().String()
		return netListener{l}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	return b
}

// app 은 앱 노릇을 하는 연결이다.
type app struct {
	*conn
	t *testing.T
}

func (b *bench) dial(port uint32) *app {
	b.t.Helper()
	c, err := net.Dial("tcp", b.addrs[port])
	if err != nil {
		b.t.Fatal(err)
	}
	b.t.Cleanup(func() { c.Close() })
	c.SetReadDeadline(time.Now().Add(20 * time.Second))
	return &app{newConn(c.(stream)), b.t}
}

type object = map[string]any

func (a *app) reply() object {
	a.t.Helper()
	line, err := a.readLine(16 << 20)
	if err != nil {
		a.t.Fatalf("reply: %v", err)
	}
	var o object
	if err := json.Unmarshal(line, &o); err != nil {
		a.t.Fatalf("reply %q: %v", line, err)
	}
	return o
}

func (b *bench) open(head object) (*app, object) {
	b.t.Helper()
	a := b.dial(portOpen)
	a.writeLine(head)
	return a, a.reply()
}

func (b *bench) opened(head object) *app {
	b.t.Helper()
	a, r := b.open(head)
	if r["ok"] != true {
		b.t.Fatalf("%v → %v", head, r)
	}
	return a
}

func (a *app) send(kind byte, body []byte) error {
	buf := append(make([]byte, frameHeader), body...)
	return (&frameWriter{w: a}).send(kind, buf, len(body))
}

// result 는 끝난 프로그램이 남긴 것이다.
type result struct {
	out, err string
	code     int
	signal   byte
	window   int
}

func (a *app) finish() result {
	a.t.Helper()
	var r result
	var out, errs bytes.Buffer
	buf := make([]byte, maxFrame)
	for {
		kind, body, err := readFrame(a, buf)
		if err != nil {
			a.t.Fatalf("no exit frame: %v (out %q)", err, tail(out.String()))
		}
		switch kind {
		case frameStdout:
			out.Write(body)
		case frameStderr:
			errs.Write(body)
		case frameWindow:
			r.window += int(le32(body))
		case frameExit:
			r.out, r.err, r.code = out.String(), errs.String(), int(le32(body))
			r.signal = body[4]
			if _, err := a.br.ReadByte(); err != io.EOF {
				a.t.Fatalf("after exit: %v, want EOF", err)
			}
			a.Close()
			return r
		}
	}
}

// until 은 출력에 want 가 나올 때까지 읽는다.
func (a *app) until(want string) string {
	a.t.Helper()
	var out strings.Builder
	buf := make([]byte, maxFrame)
	for !strings.Contains(out.String(), want) {
		kind, body, err := readFrame(a, buf)
		if err != nil {
			a.t.Fatalf("waiting for %q: %v (got %q)", want, err, tail(out.String()))
		}
		if kind == frameExit {
			a.t.Fatalf("waiting for %q: exited (got %q)", want, tail(out.String()))
		}
		if kind == frameStdout {
			out.Write(body)
		}
	}
	return out.String()
}

func le32(b []byte) uint32 {
	return uint32(b[0]) | uint32(b[1])<<8 | uint32(b[2])<<16 | uint32(b[3])<<24
}

func tail(s string) string { return s[max(0, len(s)-300):] }

func eventually(t *testing.T, what string, ok func() bool) {
	t.Helper()
	for end := time.Now().Add(10 * time.Second); time.Now().Before(end); time.Sleep(20 * time.Millisecond) {
		if ok() {
			return
		}
	}
	t.Fatalf("not in 10s: %s", what)
}

func sh(script string) []string { return []string{"/bin/sh", "-c", script} }

func alive(pidFile string) bool {
	b, err := os.ReadFile(pidFile)
	if err != nil {
		return false
	}
	st, err := os.ReadFile(filepath.Join("/proc", trim(b), "stat"))
	return err == nil && !strings.Contains(string(st), ") Z ")
}
