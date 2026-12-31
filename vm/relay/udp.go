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
	udpMost  = 256              // 한꺼번에 이어 두는 짝. 짝마다 앱에 연결 하나와 스레드 둘이 든다. 넘치면 가장 오래 조용한 것을 놓는다
	udpQueue = 64               // 앱이 받기를 기다리는 묶음. 넘치면 버린다: UDP 는 늦은 것보다 없는 것이 낫다
	udpIdle  = 60 * time.Second // 조용하면 놓는다. 화상회의와 QUIC 은 30초 안에 한 번은 보낸다
)

// udpFlow 는 한 프로그램의 소켓과 밖의 한 곳 사이다. 놓은 뒤에는 어느 쪽으로도 보내지 않는다.
type udpFlow struct {
	here, from netip.AddrPort // 돌려져 온 자리와 보낸 쪽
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

// quietest 는 가장 오래 조용한 짝이다. mu 를 쥔 채 부른다.
func (s *udpFlows) quietest() (q *udpFlow) {
	for _, f := range s.all {
		if q == nil || f.last.Load() < q.last.Load() {
			q = f
		}
	}
	return q
}

// forgetFlows 는 돌려 받은 UDP 의 짝을 모두 놓는다. 규칙은 짝이 처음 생길 때만 보므로, 길을 바꾼 뒤에도 이어 보내는 프로그램은 옛 길에 남는다.
func (o *outward) forgetFlows() {
	for _, s := range o.flows {
		s.mu.Lock()
		defer s.mu.Unlock()
	}
	forgetAll()
	for _, s := range o.flows {
		for _, f := range s.all {
			close(f.gone)
		}
		clear(s.all)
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
			if len(s.all) >= udpMost {
				s.drop(s.quietest())
			}
			way := append([]byte(nil), about[:size]...)
			f = &udpFlow{here: netip.AddrPortFrom(arrived(way), udpPort), from: from, in: make(chan []byte, udpQueue), gone: make(chan struct{})}
			f.touch()
			s.all[from] = f
			go func() {
				if err := o.carry(s.u, f, sameWay(way)); err != nil {
					log.Printf("net: udp: %v", err)
				}
				s.mu.Lock()
				s.drop(f)
				s.mu.Unlock()
			}()
		}
		s.mu.Unlock()
		f.touch()
		select {
		case f.in <- append(make([]byte, frameHeader+2, frameHeader+2+n), b[:n]...):
		default:
		}
	}
}

// carry 는 짝 하나를 앱과 잇는다. 앱과는 묶음마다 앞에 길이 2바이트를 붙여 주고받는다.
func (o *outward) carry(u *net.UDPConn, f *udpFlow, way []byte) error {
	to, err := wanted(f.here, f.from)
	if f.over() {
		return nil // 그사이 놓였다. to 는 새 짝의 것일 수 있다
	}
	if err != nil {
		return err
	}
	if to == f.here {
		return nil // 돌려진 것이 아니라 바로 왔다
	}
	return o.ask(map[string]any{"udp": true, "to": to.Addr().String(), "port": to.Port()}, nil, func(app *conn) {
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
			if f.over() {
				return
			}
			f.touch()
			u.WriteMsgUDPAddrPort(p, way, f.from)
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
