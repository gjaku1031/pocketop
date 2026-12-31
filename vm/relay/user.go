package main

import (
	"os"
	"os/user"
	"runtime"
	"strconv"
	"strings"
	"syscall"
	"unsafe"
)

// account 는 일을 돌릴 게스트의 사용자다.
type account struct {
	name, home, shell string
	uid, gid          uint32
	groups            []uint32
}

// lookAccount 는 이름이나 uid 숫자로 사용자를 찾는다. root 는 /etc/passwd 가 없는 initrd 에서도 된다.
func lookAccount(name string) (*account, error) {
	u, err := user.Lookup(name)
	if err != nil {
		if _, bad := strconv.ParseUint(name, 10, 32); bad == nil {
			u, err = user.LookupId(name)
		}
	}
	if err != nil {
		if name == "root" || name == "0" {
			return &account{name: "root", home: "/root", shell: "/bin/sh"}, nil
		}
		return nil, failf("no-user", "no user %q", name)
	}
	a := &account{name: u.Username, home: u.HomeDir, shell: loginShell(u.Username)}
	a.uid, a.gid = number(u.Uid), number(u.Gid)
	ids, _ := u.GroupIds()
	for _, id := range ids {
		a.groups = append(a.groups, number(id))
	}
	return a, nil
}

func number(s string) uint32 {
	n, _ := strconv.ParseUint(s, 10, 32)
	return uint32(n)
}

// os/user 는 셸을 주지 않는다
func loginShell(name string) string {
	b, _ := os.ReadFile("/etc/passwd")
	for line := range strings.Lines(string(b)) {
		f := strings.Split(strings.TrimSpace(line), ":")
		if len(f) == 7 && f[0] == name && f[6] != "" {
			return f[6]
		}
	}
	return "/bin/sh"
}

// runtimeDir 은 로그인한 사용자의 XDG_RUNTIME_DIR 이다. 로그인하지 않았으면 없다.
func (a *account) runtimeDir() string { return "/run/user/" + strconv.Itoa(int(a.uid)) }

// isSelf 면 사용자를 바꿀 것이 없다. root 가 아닌 시험이 이 길로 돈다.
func (a *account) isSelf() bool { return int(a.uid) == os.Geteuid() }

// credential 은 자식 프로세스에 줄 신원이다.
func (a *account) credential() *syscall.Credential {
	if a.isSelf() {
		return nil
	}
	return &syscall.Credential{Uid: a.uid, Gid: a.gid, Groups: a.groups}
}

// do 는 fn 을 이 사용자의 권한으로 돌린다: 파일의 권한 검사와 새 파일의 주인, 유닉스 소켓이 보는 상대의 uid 가 모두 그 사용자의 것이 된다.
// 리눅스의 신원은 스레드마다라 스레드 하나만 바꾸고, 잠근 채 고루틴을 끝내 Go 가 그 스레드를 버리게 한다.
func (a *account) do(fn func() error) error {
	if a.isSelf() {
		return fn()
	}
	done := make(chan error, 1)
	go func() {
		runtime.LockOSThread()
		if err := a.becomeOnThisThread(); err != nil {
			done <- err
			return
		}
		done <- fn()
	}()
	return <-done
}

func (a *account) becomeOnThisThread() error {
	// syscall.Setuid 들은 모든 스레드를 바꾼다. 여기서는 그러면 안 되므로 날호출이다
	groups := append([]uint32{a.gid}, a.groups...)
	if _, _, e := syscall.RawSyscall(syscall.SYS_SETGROUPS, uintptr(len(groups)), uintptr(unsafe.Pointer(&groups[0])), 0); e != 0 {
		return e
	}
	if _, _, e := syscall.RawSyscall(syscall.SYS_SETRESGID, uintptr(a.gid), uintptr(a.gid), uintptr(a.gid)); e != 0 {
		return e
	}
	if _, _, e := syscall.RawSyscall(syscall.SYS_SETRESUID, uintptr(a.uid), uintptr(a.uid), uintptr(a.uid)); e != 0 {
		return e
	}
	return nil
}
