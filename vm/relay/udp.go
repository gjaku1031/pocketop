package main

import (
	"encoding/binary"
	"io"
	"log"
	"net"
	"net/netip"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
)

// udpPort 는 돌려 받은 UDP 를 듣는 포트다. DNS 는 netPort 로 온다
const udpPort = 971

const (
	udpMost  = 256              // 한꺼번에 이어 두는 짝. 짝마다 앱에 연결 하나와 스레드 둘이 든다. 넘치면 room 이 가른다
	udpQueue = 64               // 앱이 받기를 기다리는 묶음. 넘치면 버린다: UDP 는 늦은 것보다 없는 것이 낫다
	udpFair  = 32               // 소켓 하나가 이만큼까지는 쓰는 것을 빼앗기지 않는다. 통화 하나도 여러 곳과 주고받는다
	udpBusy  = 5 * time.Second  // 이 안에 오갔으면 쓰는 중이다. 화상회의는 받기만 해도 이보다 자주 보낸다
	udpIdle  = 60 * time.Second // 조용하면 놓는다. 화상회의와 QUIC 은 30초 안에 한 번은 보낸다
)

// udpFlow 는 한 프로그램의 소켓과 밖의 한 곳 사이다. 놓은 뒤에는 어느 쪽으로도 보내지 않는다.
type udpFlow struct {
	here, from netip.AddrPort // 돌려져 온 자리와 보낸 쪽. 한 소켓이 여러 곳에 보내면 커널이 보낸 쪽의 포트를 짝마다 바꾼다
	who, to    netip.AddrPort // 보낸 소켓의 진짜 자리와 가려던 곳
	in         chan []byte
	last       atomic.Int64 // 마지막으로 오간 때 (UnixNano)
	gone       chan struct{}
}

func (f *udpFlow) touch() { f.last.Store(time.Now().UnixNano()) }

func (f *udpFlow) over() bool {
	select {
	case <-f.gone:
		return true
	default:
		return false
	}
}

// udpFlows 는 소켓 하나로 돌려 받은 짝들이다. 보낸 쪽으로만 찾는데, 그 짝이 어디로 가려던 것인지는 커널의 연결 추적만 안다. 그래서 여기의 짝과 커널의
// 짝은 늘 mu 를 쥔 채 함께 놓는다: 하나만 남으면 같은 소켓이 다른 곳으로 보낸 것이 앞의 곳으로 간다.
type udpFlows struct {
	u    *net.UDPConn
	mu   sync.Mutex
	all  map[netip.AddrPort]*udpFlow
	past atomic.Int64 // 모두 놓은 횟수. 그 앞에 받은 것은 어디로 가려던 것인지 이제 알 수 없다
}

// drop 은 짝 하나를 놓는다. mu 를 쥔 채 부른다.
func (s *udpFlows) drop(f *udpFlow) {
	if s.all[f.from] != f {
		return // 벌써 놓았고, 그 자리는 새 짝의 것일 수 있다
	}
	delete(s.all, f.from)
	close(f.gone)
	forget(f.here, f.from)
}

// room 은 who 가 짝을 하나 더 둘 자리를 낸다. 자리를 많이 차지한 소켓이 있으면 그 소켓의 가장 조용한 것을 놓는다: 토런트는 소켓 하나로 수백 곳에 보낸다.
// 없으면 조용한 것만 놓는다. 쓰는 것을 서로 밀어내면 아무도 답을 받지 못하므로 그때는 새 것을 버린다. mu 를 쥔 채 부른다.
func (s *udpFlows) room(who netip.AddrPort) bool {
	if len(s.all) < udpMost {
		return true
	}
	has, most := map[netip.AddrPort]int{}, 0
	for _, f := range s.all {
		has[f.who]++
		most = max(most, has[f.who])
	}
	greedy := most > udpFair && most > has[who]+1
	var q *udpFlow
	for _, f := range s.all {
		if (!greedy || has[f.who] == most) && (q == nil || f.last.Load() < q.last.Load()) {
			q = f
		}
	}
	if !greedy && time.Since(time.Unix(0, q.last.Load())) < udpBusy {
		return false
	}
	s.drop(q)
	return true
}

// forgetFlows 는 돌려 받은 UDP 의 짝을 모두 놓는다. 규칙은 짝이 처음 생길 때만 보므로, 길을 바꾼 뒤에도 이어 보내는 프로그램은 옛 길에 남는다.
func (o *outward) forgetFlows() {
	for _, s := range o.flows {
		s.mu.Lock()
		defer s.mu.Unlock()
	}
	for _, s := range o.flows {
		for _, f := range s.all {
			close(f.gone)
		}
		clear(s.all)
	}
	forgetAll()
	for _, s := range o.flows {
		drain(s.u)
		s.past.Add(1)
	}
}

// drain 은 받아 두고 아직 읽지 않은 것을 버린다.
func drain(u *net.UDPConn) {
	raw, err := u.SyscallConn()
	if err != nil {
		return
	}
	raw.Control(func(fd uintptr) {
		var b [1]byte
		for err := error(nil); err == nil || err == syscall.EINTR; {
			_, _, err = syscall.Recvfrom(int(fd), b[:], syscall.MSG_DONTWAIT)
		}
	})
}

// serve 는 돌려 받은 UDP 를 짝마다 앱에 넘긴다.
func (s *udpFlows) serve(o *outward) {
	b, about := make([]byte, maxQuery), make([]byte, 64)
	for {
		n, size, _, from, err := s.u.ReadMsgUDPAddrPort(b, about)
		past := s.past.Load()
		if err != nil {
			log.Printf("net: %v", err)
			time.Sleep(100 * time.Millisecond)
			continue
		}
		s.mu.Lock()
		if past != s.past.Load() {
			s.mu.Unlock()
			continue
		}
		f := s.all[from]
		if f == nil {
			f = s.meet(o, from, append([]byte(nil), about[:size]...))
		}
		s.mu.Unlock()
		if f == nil {
			continue
		}
		f.touch()
		select {
		case f.in <- append(make([]byte, frameHeader+2, frameHeader+2+n), b[:n]...):
		default:
		}
	}
}

// meet 은 새 짝을 만들어 앱과 잇기 시작한다. 자리가 없거나 돌려진 것이 아니면 nil 이다. mu 를 쥔 채 부른다.
func (s *udpFlows) meet(o *outward, from netip.AddrPort, way []byte) *udpFlow {
	here := netip.AddrPortFrom(arrived(way), udpPort)
	t, err := wanted(here, from)
	if err != nil || t.to == here || !s.room(t.from) {
		return nil
	}
	f := &udpFlow{here: here, from: from, who: t.from, to: t.to, in: make(chan []byte, udpQueue), gone: make(chan struct{})}
	s.all[from] = f
	go func() {
		if err := s.carry(o, f, sameWay(way)); err != nil && !f.over() {
			log.Printf("net: udp: %v", err)
		}
		s.mu.Lock()
		s.drop(f)
		s.mu.Unlock()
	}()
	return f
}

// answer 는 밖에서 온 답을 프로그램에 준다. 짝이 놓이는 사이에 나가면 새 짝의 상대에게서 온 것처럼 닿으므로 mu 를 쥐고 보낸다.
func (s *udpFlows) answer(f *udpFlow, p, way []byte) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if f.over() {
		return false
	}
	s.u.WriteMsgUDPAddrPort(p, way, f.from)
	return true
}

// carry 는 짝 하나를 앱과 잇는다. 앱과는 묶음마다 앞에 길이 2바이트를 붙여 주고받는다.
func (s *udpFlows) carry(o *outward, f *udpFlow, way []byte) error {
	return o.ask(map[string]any{"udp": true, "to": f.to.Addr().String(), "port": f.to.Port()}, nil, func(app *conn) {
		in := newConn(framedStream{app, newFrameBody(app)})
		if !agreed(in) {
			return
		}
		done := make(chan struct{})
		defer close(done)
		go func() {
			defer app.Close()
			out, look := &frameWriter{w: app}, time.NewTicker(udpIdle/4)
			defer look.Stop()
			for {
				select {
				case p := <-f.in:
					n := len(p) - frameHeader
					binary.BigEndian.PutUint16(p[frameHeader:], uint16(n-2))
					if out.send(frameStdout, p, n) != nil {
						return
					}
				case <-look.C:
					if time.Since(time.Unix(0, f.last.Load())) > udpIdle {
						return
					}
				case <-f.gone:
					return
				case <-done:
					return
				}
			}
		}()
		b := make([]byte, maxQuery)
		for {
			var size [2]byte
			if _, err := io.ReadFull(in, size[:]); err != nil {
				return
			}
			p := b[:binary.BigEndian.Uint16(size[:])]
			if _, err := io.ReadFull(in, p); err != nil {
				return
			}
			f.touch()
			if !s.answer(f, p, way) {
				return
			}
		}
	})
}

// arrived 는 묶음이 온 우리 주소다.
func arrived(about []byte) netip.Addr {
	all, _ := syscall.ParseSocketControlMessage(about)
	for _, m := range all {
		switch {
		case m.Header.Level == syscall.SOL_IP && m.Header.Type == syscall.IP_PKTINFO:
			return netip.AddrFrom4([4]byte(m.Data[8:12]))
		case m.Header.Level == syscall.SOL_IPV6 && m.Header.Type == syscall.IPV6_PKTINFO:
			return netip.AddrFrom16([16]byte(m.Data[:16]))
		}
	}
	return netip.Addr{}
}
