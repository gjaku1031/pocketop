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
	udpMost  = 256              // 한꺼번에 이어 두는 짝. 짝마다 앱에 연결 하나와 스레드 둘이 든다
	udpQueue = 64               // 앱이 받기를 기다리는 묶음. 넘치면 버린다: UDP 는 늦은 것보다 없는 것이 낫다
	udpIdle  = 60 * time.Second // 조용하면 놓는다. 화상회의와 QUIC 은 30초 안에 한 번은 보낸다
)

// udpFlow 는 한 프로그램의 소켓과 밖의 한 곳 사이다.
type udpFlow struct {
	in   chan []byte
	last atomic.Int64 // 마지막으로 오간 때 (UnixNano)
}

func (f *udpFlow) touch() { f.last.Store(time.Now().UnixNano()) }

// serveFlows 는 돌려 받은 UDP 를 짝마다 앱에 넘긴다.
func (o *outward) serveFlows(u *net.UDPConn) {
	var mu sync.Mutex
	flows := map[netip.AddrPort]*udpFlow{}
	b, about := make([]byte, maxQuery), make([]byte, 64)
	for {
		n, size, _, from, err := u.ReadMsgUDPAddrPort(b, about)
		if err != nil {
			log.Printf("net: %v", err)
			time.Sleep(100 * time.Millisecond)
			continue
		}
		mu.Lock()
		f := flows[from]
		if f == nil {
			if len(flows) >= udpMost {
				mu.Unlock()
				continue
			}
			f = &udpFlow{in: make(chan []byte, udpQueue)}
			flows[from] = f
			way := append([]byte(nil), about[:size]...)
			go func() {
				here := netip.AddrPortFrom(arrived(way), udpPort)
				if err := o.carry(u, f, here, from, sameWay(way)); err != nil {
					log.Printf("net: udp: %v", err)
				}
				mu.Lock()
				delete(flows, from)
				mu.Unlock()
				forget(here, from)
			}()
		}
		mu.Unlock()
		f.touch()
		select {
		case f.in <- append(make([]byte, frameHeader+2, frameHeader+2+n), b[:n]...):
		default:
		}
	}
}

// carry 는 짝 하나를 앱과 잇는다. 앱과는 묶음마다 앞에 길이 2바이트를 붙여 주고받는다.
func (o *outward) carry(u *net.UDPConn, f *udpFlow, here, from netip.AddrPort, way []byte) error {
	to, err := wanted(here, from)
	if err != nil {
		return err
	}
	if to == here {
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
			u.WriteMsgUDPAddrPort(p, way, from)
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
