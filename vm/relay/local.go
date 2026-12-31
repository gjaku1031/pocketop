package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"time"
	"unsafe"
)

// localSocket 은 게스트의 스크립트가 relay 에게 사건을 알리는 소켓의 이름이다 (<runDir>/relay.sock).
const localSocket = "relay"

// ucred 는 커널의 struct ucred.
type ucred struct {
	Pid      int32
	Uid, Gid uint32
}

func peerCred(c *net.UnixConn) (ucred, error) {
	var u ucred
	rc, err := c.SyscallConn()
	if err != nil {
		return u, err
	}
	var e syscall.Errno
	err = rc.Control(func(fd uintptr) {
		size := uint32(unsafe.Sizeof(u))
		_, _, e = syscall.Syscall6(syscall.SYS_GETSOCKOPT, fd, syscall.SOL_SOCKET, syscall.SO_PEERCRED,
			uintptr(unsafe.Pointer(&u)), uintptr(unsafe.Pointer(&size)), 0)
	})
	if err == nil && e != 0 {
		err = e
	}
	return u, err
}

// serveLocal 은 게스트에서 온 사건을 받는다. 한 줄에 {"event":"이름", …} 하나, 답도 한 줄.
func (r *relay) serveLocal(l net.Listener) {
	for {
		g, err := l.Accept()
		if errors.Is(err, net.ErrClosed) {
			return
		}
		if err != nil {
			// fd 가 모자란 것. 여기서 그만두면 스크립트들은 받는 이 없는 소켓에 붙어 기다린다
			log.Printf("relay.sock: %v", err)
			time.Sleep(100 * time.Millisecond)
			continue
		}
		go func() {
			c := newConn(g.(stream))
			defer c.Close()
			cred, err := peerCred(g.(*net.UnixConn))
			if err != nil || !r.allowed(cred.Uid) {
				c.writeLine(failure(0, failf("denied", "uid %d", cred.Uid)))
				return
			}
			for {
				line, err := c.readLine(maxEvent)
				if err != nil {
					return
				}
				if err := r.events.publish(line, cred.Uid); err != nil {
					c.writeLine(failure(0, err))
				} else {
					c.writeLine(okLine{true})
				}
			}
		}()
	}
}

// eventWait 는 스크립트가 relay 를 기다리는 한도다. relay 가 멎었다고 부팅과 설치까지 멎으면 안 된다: 못 알린 사건은 못 알린 채로 둔다.
var eventWait = 5 * time.Second

// sendEvent 는 명령 `pocketop-relay event <이름> [칸=값 …]` 이다. 값은 JSON 으로 읽히면 그 형으로, 아니면 글로 보낸다.
func sendEvent(dir string, args []string) error {
	if len(args) == 0 {
		return fmt.Errorf("usage: pocketop-relay event <name> [key=value ...]")
	}
	fields := map[string]any{}
	for _, a := range args[1:] {
		k, v, ok := strings.Cut(a, "=")
		if !ok {
			return fmt.Errorf("not key=value: %s", a)
		}
		fields[k] = v
		if json.Valid([]byte(v)) {
			fields[k] = json.RawMessage(v)
		}
	}
	fields["event"] = args[0]
	g, err := net.DialTimeout("unix", filepath.Join(dir, localSocket+".sock"), eventWait)
	if err != nil {
		return err
	}
	g.SetDeadline(time.Now().Add(eventWait))
	c := newConn(g.(stream))
	defer c.Close()
	if err := c.writeLine(fields); err != nil {
		return err
	}
	line, err := c.readLine(maxEvent)
	if err != nil {
		return err
	}
	var reply failLine
	if err := json.Unmarshal(line, &reply); err != nil {
		return err
	}
	if !reply.OK {
		return fmt.Errorf("%s", reply.Msg)
	}
	return nil
}

// callApp 은 명령 `pocketop-relay call <이름>` 이다: 표준 입력을 앱에 보내고 앱의 답을 표준 출력에 낸다. 소켓을 다루지 못하는 스크립트용.
func callApp(dir string, args []string) error {
	if len(args) != 1 {
		return fmt.Errorf("usage: pocketop-relay call <name>")
	}
	g, err := net.Dial("unix", filepath.Join(dir, args[0]+".sock"))
	if err != nil {
		return err
	}
	defer g.Close()
	go func() {
		copyBytes(g, os.Stdin)
		g.(stream).CloseWrite()
	}()
	n, err := copyBytes(os.Stdout, g)
	if err == nil && n == 0 {
		return fmt.Errorf("the app is not answering")
	}
	return err
}
