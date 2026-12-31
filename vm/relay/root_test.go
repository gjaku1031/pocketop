package main

import (
	"io"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
)

// root 로 도는 relay 가 일마다 사용자를 바꾸는지. test.sh root 가 docker 안에서 돌린다.
func rootBench(t *testing.T) *bench {
	if os.Getenv("RELAY_ROOT") == "" {
		t.Skip("test.sh root 로 돈다")
	}
	b := newBench(t)
	b.defaultUser = "ubuntu"
	return b
}

func TestRootRunsAsTheUser(t *testing.T) {
	b := rootBench(t)
	r := b.opened(object{"open": "run", "argv": sh("id -u; id -G; echo $HOME $USER $SHELL; pwd; cat /proc/self/oom_score_adj")}).finish()
	want, _ := exec.Command("su", "ubuntu", "-c", "id -G").Output()
	lines := strings.Split(r.out, "\n")
	if lines[0] != "1000" || lines[1] != trim(want) || !strings.Contains(lines[1], "4321") || lines[2] != "/home/ubuntu ubuntu /bin/bash" || lines[3] != "/home/ubuntu" || lines[4] != "0" {
		t.Fatalf("%q, groups %q", lines, want)
	}
	if r := b.opened(object{"open": "run", "argv": sh("id -u; id -G; echo $HOME"), "user": "root"}).finish(); r.out != "0\n0\n/root\n" {
		t.Fatalf("%q", r.out)
	}
	if r := b.opened(object{"open": "run", "argv": sh("id -u"), "user": "1000"}).finish(); r.out != "1000\n" {
		t.Fatalf("%q", r.out)
	}
	// 사용자가 못 들어가는 폴더
	if _, r := b.open(object{"open": "run", "argv": []string{"ls"}, "cwd": "/root/x"}); r["error"] != "denied" {
		t.Fatal(r)
	}
}

func TestRootTerminalBelongsToTheUser(t *testing.T) {
	b := rootBench(t)
	r := b.opened(object{"open": "pty", "argv": sh(`stat -c %U "$(tty)"; echo hi > "$(tty)"`)}).finish()
	if r.out != "ubuntu\r\nhi\r\n" {
		t.Fatalf("%q", r.out)
	}
}

// 데스크탑보다 먼저 연 터미널에도 로그인한 환경이 있다: 사용자의 systemd 를 띄우고 기다린 뒤 연다. 가짜 systemctl 이 부른 것을 적는다.
func TestRootTerminalHasTheLoginEnvironment(t *testing.T) {
	b := rootBench(t)
	bin, asked := t.TempDir(), t.TempDir()+"/asked"
	fake := "#!/bin/sh\necho \"$@\" >> " + asked + "\nmkdir -p /run/user/1000 && : > /run/user/1000/bus\n"
	if err := os.WriteFile(bin+"/systemctl", []byte(fake), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll("/run/systemd/system", 0o755); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.RemoveAll("/run/systemd/system"); os.RemoveAll("/run/user/1000") })
	t.Setenv("PATH", bin+":"+os.Getenv("PATH"))
	env := object{"open": "run", "argv": sh(`echo "$XDG_RUNTIME_DIR $DBUS_SESSION_BUS_ADDRESS"`)}
	if r := b.opened(env).finish(); r.out != " \n" {
		t.Fatalf("run 은 띄우지 않는다: %q", r.out)
	}
	env["open"] = "pty"
	open := func(why string, times int) {
		t.Helper()
		if r := b.opened(env).finish(); r.out != "/run/user/1000 unix:path=/run/user/1000/bus\r\n" {
			t.Fatalf("%s: %q", why, r.out)
		}
		if got, _ := os.ReadFile(asked); string(got) != strings.Repeat("start user@1000.service\n", times) {
			t.Fatalf("%s: %q", why, got)
		}
	}
	open("없으면 띄운다", 1)
	os.Remove("/run/user/1000/bus")
	bus, err := net.ListenUnix("unix", &net.UnixAddr{Name: "/run/user/1000/bus", Net: "unix"})
	if err != nil {
		t.Fatal(err)
	}
	open("떠 있으면 그대로 연다", 1)
	bus.SetUnlinkOnClose(false)
	bus.Close()
	open("소켓 파일만 남았으면 다시 띄운다", 2)
	env["user"] = "root"
	b.opened(env).finish()
	if got, _ := os.ReadFile(asked); strings.Count(string(got), "\n") != 2 {
		t.Fatalf("root 의 것은 띄우지 않는다: %q", got)
	}
}

func TestRootFilesBelongToTheUser(t *testing.T) {
	b := rootBench(t)
	owner := func(path string) uint32 {
		st, err := os.Stat(path)
		if err != nil {
			t.Fatal(err)
		}
		return st.Sys().(*syscall.Stat_t).Uid
	}
	put := func(path, user, body string) object {
		a, r := b.open(object{"open": "file", "do": "put", "path": path, "user": user, "size": len(body), "parents": true})
		if r["ok"] != true {
			return r
		}
		a.Write([]byte(body))
		return a.reply()
	}
	if r := put("~/.config/x/y", "", "abc"); r["ok"] != true {
		t.Fatal(r)
	}
	if owner("/home/ubuntu/.config/x/y") != 1000 || owner("/home/ubuntu/.config/x") != 1000 {
		t.Fatal("not the user's")
	}
	// root 로 고쳐도 주인은 그대로
	if r := put("/home/ubuntu/.config/x/y", "root", "def"); r["ok"] != true || owner("/home/ubuntu/.config/x/y") != 1000 {
		t.Fatal(r)
	}
	if r := put("/etc/x", "", "abc"); r["error"] != "denied" {
		t.Fatal(r)
	}
	if _, r := b.open(object{"open": "file", "do": "get", "path": "/etc/shadow"}); r["error"] != "denied" {
		t.Fatal(r)
	}
	if _, r := b.open(object{"open": "file", "do": "list", "path": "/root"}); r["error"] != "denied" {
		t.Fatal(r)
	}
	// relay 자신은 여전히 root 다
	a, r := b.open(object{"open": "file", "do": "get", "path": "/etc/shadow", "user": "root"})
	if all, _ := io.ReadAll(a); r["ok"] != true || len(all) == 0 || os.Geteuid() != 0 {
		t.Fatal(r)
	}
}

// 올리는 중에 자리가 차면 다 보내기 전에 까닭이 온다. /small 은 test.sh 가 만든 1MB 짜리 tmpfs.
func TestRootUploadToAFullDisk(t *testing.T) {
	b := rootBench(t)
	a := b.opened(object{"open": "file", "do": "put", "path": "/small/x", "user": "root"})
	for range 40 {
		a.send(frameStdin, make([]byte, maxFrame))
	}
	if r := a.reply(); r["error"] != "no-space" {
		t.Fatal(r)
	}
	if left, _ := os.ReadDir("/small"); len(left) != 0 {
		t.Fatal(left)
	}
}

func TestRootSocketShowsTheUser(t *testing.T) {
	b := rootBench(t)
	path := filepath.Join(b.runDir, "who")
	l, err := net.Listen("unix", path)
	if err != nil {
		t.Fatal(err)
	}
	os.Chmod(b.runDir, 0o755)
	os.Chmod(path, 0o666)
	for user, want := range map[string]uint32{"": 1000, "root": 0} {
		got := make(chan uint32, 1)
		go func() {
			g, _ := l.Accept()
			cred, _ := peerCred(g.(*net.UnixConn))
			g.Close()
			got <- cred.Uid
		}()
		b.opened(object{"open": "socket", "path": path, "user": user}).Close()
		if uid := <-got; uid != want {
			t.Fatalf("%q came as %d", user, uid)
		}
	}
}

func TestRootCallsAreRefusedToOthers(t *testing.T) {
	b := rootBench(t)
	os.Chmod(b.runDir, 0o755)
	a := b.dial(portCall)
	a.writeLine(object{"serve": []string{"command"}})
	eventually(t, "parked", func() bool { return b.calls.spare()["command"] == 1 })
	nobody := &account{name: "nobody", uid: 65534, gid: 65534}
	err := nobody.do(func() error {
		g, err := net.Dial("unix", filepath.Join(b.runDir, "command.sock"))
		if err != nil {
			return err
		}
		defer g.Close()
		if all, _ := io.ReadAll(g); len(all) != 0 {
			t.Errorf("%q", all)
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	if b.calls.spare()["command"] != 1 {
		t.Fatal("the app was called")
	}
}
