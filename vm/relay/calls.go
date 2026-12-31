package main

import (
	"errors"
	"io/fs"
	"log"
	"net"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"sync"
	"time"
)

// 게스트가 불렀는데 앱의 빈 연결이 없을 때 기다리는 한도. 앱은 하나를 쓰면 곧 채우므로 보통은 바로 온다.
// 이만큼 없으면 앱이 죽었거나 그 이름을 받지 않는 것이다
const callWait = 5 * time.Second

var callName = regexp.MustCompile(`^[a-z][a-z0-9-]{0,31}$`)

// calls 는 게스트가 앱을 부르는 길이다(7004). 앱이 빈 연결을 걸어 두며 받을 이름을 말하고, 게스트 프로그램은
// <runDir>/<이름>.sock 에 붙는다. 이름은 앱이 정하므로 새 이름이 생겨도 relay 는 바뀌지 않는다.
type calls struct {
	dir     string
	allowed func(uid uint32) bool

	mu      sync.Mutex
	sockets map[string]net.Listener
	idle    []*idleConn // 앞의 것이 오래 기다린 것
	waiting []*caller
}

// idleConn 은 앱이 걸어 둔 연결이다.
type idleConn struct {
	*conn
	names  []string
	framed bool        // 부름의 바이트를 틀에 싼다
	guest  chan stream // 이을 게스트. nil 이면 잇지 못한 것
}

// caller 는 게스트에서 붙은 프로그램이다.
type caller struct {
	name string
	got  chan *idleConn
}

type callLine struct {
	Name string `json:"name"`
	UID  uint32 `json:"uid"`
	Pid  int32  `json:"pid"`
}

// park 는 앱이 7004 에 건 연결 하나를 맡는다.
func (s *calls) park(c *conn) {
	head, err := c.readHead()
	if err != nil {
		c.Close()
		return
	}
	var h struct {
		Serve  []string
		Framed bool
	}
	if err = parse(head, &h); err == nil {
		err = s.listen(h.Serve)
	}
	if err != nil {
		log.Printf("call: %v", err)
		c.writeLine(failure(0, err))
		finish(c)
		return
	}
	ic := &idleConn{c, h.Serve, h.Framed, make(chan stream, 1)}
	s.offer(ic)
	// 부름이 오기 전에 앱은 아무것도 보내지 않는다. 그러니 부름 없이 읽기가 끝나면 앱이 사라진 것이다.
	// 부름이 온 뒤에는 앱의 첫 바이트가 여기서 읽힌다 (br 이 쥐고 있어 아래에서 다시 읽힌다)
	_, err = c.br.Peek(1)
	if s.withdraw(ic) {
		if err == nil {
			log.Printf("call: app spoke before a call")
		}
		c.Close()
		return
	}
	if guest := <-ic.guest; guest != nil {
		_, down := ways(ic.framed)
		down(c, guest)
	}
	c.Close()
}

// offer 는 빈 연결을 내놓는다. 기다리던 부름이 있으면 바로 준다.
func (s *calls) offer(ic *idleConn) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for i, w := range s.waiting {
		if slices.Contains(ic.names, w.name) {
			s.waiting = slices.Delete(s.waiting, i, i+1)
			w.got <- ic
			return
		}
	}
	s.idle = append(s.idle, ic)
}

// withdraw 는 아직 쓰이지 않은 연결을 거둔다. 이미 부름에 쓰였으면 false.
func (s *calls) withdraw(ic *idleConn) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	i := slices.Index(s.idle, ic)
	if i < 0 {
		return false
	}
	s.idle = slices.Delete(s.idle, i, i+1)
	return true
}

// take 는 이름을 받는 빈 연결을 꺼낸다. callWait 안에 오지 않으면 nil.
func (s *calls) take(name string) *idleConn {
	s.mu.Lock()
	for i, ic := range s.idle {
		if slices.Contains(ic.names, name) {
			s.idle = slices.Delete(s.idle, i, i+1)
			s.mu.Unlock()
			return ic
		}
	}
	w := &caller{name, make(chan *idleConn, 1)}
	s.waiting = append(s.waiting, w)
	s.mu.Unlock()
	select {
	case ic := <-w.got:
		return ic
	case <-time.After(callWait):
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if i := slices.Index(s.waiting, w); i >= 0 {
		s.waiting = slices.Delete(s.waiting, i, i+1)
		return nil
	}
	return <-w.got // 거두는 사이에 왔다
}

// spare 는 이름마다 지금 비어 있는 연결의 수다 (상태 답하기).
func (s *calls) spare() map[string]int {
	s.mu.Lock()
	defer s.mu.Unlock()
	n := map[string]int{}
	for name := range s.sockets {
		n[name] = 0
	}
	for _, ic := range s.idle {
		for _, name := range ic.names {
			n[name]++
		}
	}
	return n
}

// listen 은 아직 없는 이름의 소켓을 연다.
func (s *calls) listen(names []string) error {
	if len(names) == 0 {
		return failf("bad-request", "serve is empty")
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, name := range names {
		if !callName.MatchString(name) || name == localSocket {
			return failf("bad-request", "name %q", name)
		}
		if s.sockets[name] != nil {
			continue
		}
		l, err := listenUnix(filepath.Join(s.dir, name+".sock"))
		if err != nil {
			return err
		}
		s.sockets[name] = l
		go s.accept(name, l)
	}
	return nil
}

// listenUnix 는 앞선 relay 가 남긴 소켓을 치우고 새로 연다. 누가 붙는지는 붙은 뒤 uid 로 본다.
func listenUnix(path string) (net.Listener, error) {
	if st, err := os.Lstat(path); err == nil && st.Mode()&os.ModeSocket != 0 {
		os.Remove(path)
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return nil, err
	}
	l, err := net.Listen("unix", path)
	if err != nil {
		return nil, err
	}
	if err := os.Chmod(path, 0o666); err != nil && !errors.Is(err, fs.ErrNotExist) {
		l.Close()
		return nil, err
	}
	return l, nil
}

func (s *calls) accept(name string, l net.Listener) {
	for {
		g, err := l.Accept()
		if errors.Is(err, net.ErrClosed) {
			return
		}
		if err != nil {
			log.Printf("call %s: %v", name, err)
			time.Sleep(100 * time.Millisecond) // fd 가 모자란 것. 바로 되풀이하면 CPU 만 쓴다
			continue
		}
		go s.call(name, g.(*net.UnixConn))
	}
}

// call 은 게스트의 부름 하나를 앱의 빈 연결에 잇는다.
func (s *calls) call(name string, guest *net.UnixConn) {
	cred, err := peerCred(guest)
	if err != nil || !s.allowed(cred.Uid) {
		log.Printf("call %s: refused uid %d", name, cred.Uid)
		guest.Close()
		return
	}
	for {
		app := s.take(name)
		if app == nil {
			log.Printf("call %s: the app is not answering", name)
			guest.Close()
			return
		}
		if app.writeLine(callLine{name, cred.Uid, cred.Pid}) != nil {
			app.guest <- nil // 막 죽은 연결이었다. 다음 것으로
			continue
		}
		up, _ := ways(app.framed)
		go up(app.conn, guest)
		app.guest <- guest // 앱 → 게스트 쪽은 park 가 잇는다
		return
	}
}
