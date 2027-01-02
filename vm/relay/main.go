// pocketop-relay 는 가상 머신 안 우분투와 안드로이드 앱을 잇는 데몬이다. 규약은 docs/avf/PROTOCOL.md.
package main

import (
	"context"
	"flag"
	"fmt"
	"log"
	"net"
	"os"
	"path/filepath"
	"runtime"
	"sync"
	"sync/atomic"
	"time"
)

// 앱의 연결을 받는 포트. 7001 은 커널 모듈의 것이다
const (
	portControl = 7000
	portInput   = 7002
	portOpen    = 7003
	portCall    = 7004
	portPhone   = 7005
)

// version 은 지을 때 넣는다 (build.sh)
var version = "dev"

// relay 는 데몬 하나의 모든 것이다.
type relay struct {
	runDir      string // 게스트의 프로그램이 붙는 소켓의 폴더
	defaultUser string // 앱이 사용자를 말하지 않은 일을 돌릴 사용자
	shutdown    func(force bool)

	events *events
	calls  *calls
	phone  phoneFiles
	out    *outward
	folder sync.Mutex // 폰의 폴더를 붙이고 떼는 일은 하나씩
	jobs   atomic.Int64

	mu        sync.Mutex
	control   *conn
	portsStop context.CancelFunc
}

func newRelay(runDir, defaultUser string) *relay {
	r := &relay{runDir: runDir, defaultUser: defaultUser, shutdown: shutdown, events: newEvents(filepath.Join(runDir, "events")), phone: make(phoneFiles, 1)}
	r.calls = &calls{dir: runDir, allowed: r.allowed, sockets: map[string]net.Listener{}}
	r.out = &outward{calls: r.calls, nft: runNft}
	return r
}

// allowed 는 게스트에서 앱을 부를 수 있는 uid 인지다: root 와 데스크탑의 사용자. 앱을 부르면 폰의 일을 시킬 수 있으므로
// 다른 서비스의 계정(www-data 등)에는 열지 않는다.
func (r *relay) allowed(uid uint32) bool {
	if uid == 0 {
		return true
	}
	a, err := lookAccount(r.defaultUser)
	return err == nil && a.uid == uid
}

// serve 는 한 포트에 오는 연결마다 fn 을 돌린다.
func serve(l listener, fn func(*conn)) {
	for {
		s, err := l.accept()
		if err != nil {
			log.Printf("accept: %v", err)
			time.Sleep(100 * time.Millisecond) // fd 가 모자란 것. 바로 되풀이하면 CPU 만 쓴다
			continue
		}
		go fn(newConn(s))
	}
}

// start 는 포트마다 listen 이 준 곳에서 받기 시작한다.
func (r *relay) start(listen func(port uint32) (listener, error)) error {
	local, err := listenUnix(filepath.Join(r.runDir, localSocket+".sock"))
	if err != nil {
		return err
	}
	go r.serveLocal(local)

	var in *input
	if dev, err := openUinput(); err != nil {
		log.Printf("input is off: %v", err) // 화면 없는 시험대. 나머지는 돈다
	} else {
		in = newInput(dev)
	}
	for _, p := range []struct {
		port uint32
		fn   func(*conn)
	}{
		{portInput, func(c *conn) {
			if in == nil {
				c.Close()
				return
			}
			in.serve(c)
		}},
		{portOpen, r.serveOpen},
		{portCall, r.calls.park},
		{portPhone, r.phone.serve},
		{portControl, r.serveControl}, // 앱은 이것이 답하면 켜진 것으로 본다. 그래서 맨 뒤에 연다
	} {
		l, err := listen(p.port)
		if err != nil {
			return fmt.Errorf("port %d: %w", p.port, err)
		}
		go serve(l, p.fn)
	}
	return nil
}

func init() {
	// 첫 스레드를 main 이 쥐고 있게 한다: account.do 가 신원을 바꾼 스레드가 첫 스레드면 /proc/<pid> 가 그 사용자의 것으로 보인다
	runtime.LockOSThread()
}

func main() {
	log.SetFlags(0)
	runDir := flag.String("run-dir", "/run/pocketop", "directory of the sockets for guest programs")
	user := flag.String("user", "ubuntu", "account for jobs that name no user")
	flag.Usage = func() {
		fmt.Fprintln(os.Stderr, "usage: pocketop-relay [flags]\n       pocketop-relay event <name> [key=value ...]\n       pocketop-relay call <name>\n       pocketop-relay hold\n       pocketop-relay version")
		flag.PrintDefaults()
	}
	flag.Parse()
	switch flag.Arg(0) {
	case "":
	case "version":
		fmt.Printf("%s protocol=%d %s\n", version, protocol, runtime.GOARCH)
		return
	case "hold":
		if err := holdNet(); err != nil {
			fmt.Fprintln(os.Stderr, "pocketop-relay:", err)
			os.Exit(1)
		}
		return
	case "event", "call":
		fn := sendEvent
		if flag.Arg(0) == "call" {
			fn = callApp
		}
		if err := fn(*runDir, flag.Args()[1:]); err != nil {
			fmt.Fprintln(os.Stderr, "pocketop-relay:", err)
			os.Exit(1)
		}
		return
	default:
		flag.Usage()
		os.Exit(2)
	}
	if os.Geteuid() == 0 {
		protectFromOOM()
	}
	if inUbuntu() {
		if err := closePhone(phoneFilesPath); err != nil {
			log.Printf("%s looks empty until the phone is there: %v", phoneFilesPath, err)
		}
	}
	r := newRelay(*runDir, *user)
	r.out.guard()
	if os.Geteuid() == 0 {
		go r.watchOOM("/dev/kmsg", oomKills)
	}
	if err := r.start(listenOn); err != nil {
		log.Fatal(err)
	}
	log.Printf("pocketop-relay %s protocol %d", version, protocol)
	select {}
}
