package main

import (
	"errors"
	"io"
	"net"
	"strconv"
	"strings"
	"syscall"
	"time"
)

// 게스트의 서버가 이 안에 받지 않으면 없는 것으로 본다. 같은 기계 안이라 길 까닭이 없다
const dialWait = 5 * time.Second

func openSocket(r *relay, c *conn, head []byte) error {
	var h struct {
		Path, User string
		Framed     bool
	}
	if err := parse(head, &h); err != nil {
		return err
	}
	if h.Path == "" {
		return failf("bad-request", "path is empty")
	}
	a, err := r.account(h.User)
	if err != nil {
		return err
	}
	var to net.Conn
	// 받는 쪽(D-Bus, PipeWire)은 상대의 uid 를 본다. 그 사용자로 붙는다
	err = a.do(func() (err error) {
		for end := time.Now().Add(dialWait); ; time.Sleep(10 * time.Millisecond) {
			to, err = net.Dial("unix", h.Path)
			// 유닉스 소켓은 기다리는 줄이 차면 막히지 않고 EAGAIN 을 준다
			if !errors.Is(err, syscall.EAGAIN) || time.Now().After(end) {
				return err
			}
		}
	})
	if err != nil {
		return err
	}
	return join(c, to.(stream), h.Framed)
}

func openTCP(r *relay, c *conn, head []byte) error {
	var h struct {
		Host   string
		Port   uint16
		From   string
		Framed bool
	}
	if err := parse(head, &h); err != nil {
		return err
	}
	if h.Port == 0 {
		return failf("bad-request", "port is missing")
	}
	near := net.Dialer{Timeout: dialWait}
	if h.From != "" {
		// 밖의 기계마다 다른 주소로 보이게 (PROTOCOL.md 의 from). 127.0.0.0/8 은 모두 이 기계의 것이라 놓아 둘 일이 없다
		ip := net.ParseIP(h.From)
		if ip == nil || ip.To4() == nil || !ip.IsLoopback() {
			return failf("bad-request", "from %q is not in 127.0.0.0/8", h.From)
		}
		near.LocalAddr = &net.TCPAddr{IP: ip}
	}
	hosts := []string{h.Host}
	if h.Host == "" {
		hosts = []string{"127.0.0.1", "::1"} // localhost 를 IPv6 로만 여는 개발 서버가 있다
	}
	var first error
	for _, host := range hosts {
		d := near
		if strings.Contains(host, ":") {
			d.LocalAddr = nil // IPv6 의 localhost 는 주소가 하나뿐이다
		}
		to, err := d.Dial("tcp", net.JoinHostPort(host, strconv.Itoa(int(h.Port))))
		if err == nil {
			return join(c, to.(stream), h.Framed)
		}
		if first == nil {
			first = err
		}
	}
	return first
}

// join 은 답을 쓰고 두 연결을 끝까지 잇는다.
func join(c *conn, to stream, framed bool) error {
	if err := c.writeLine(okLine{true}); err != nil {
		to.Close()
		return nil
	}
	up, down := ways(framed)
	done := make(chan struct{})
	go func() { defer close(done); up(c, to) }()
	down(c, to)
	<-done
	return nil
}

// ways 는 두 방향을 맡는 함수다.
func ways(framed bool) (up, down func(c *conn, guest stream)) {
	if framed {
		return toAppFramed, toGuestFramed
	}
	return toApp, toGuest
}

// toApp 은 게스트가 주는 것을 앱으로 보낸다. 게스트가 다 보냈으면 앱은 EOF 를 읽는다.
func toApp(c *conn, from stream) {
	if _, err := copyBytes(c, from); err != nil {
		c.Close()
		return
	}
	c.CloseWrite()
}

// toGuest 는 앱이 주는 것을 게스트로 보낸다. 앱은 제 vsock 의 한쪽만 닫을 수 없으므로(SELinux 가 shutdown 을 막는다)
// 앱 쪽의 EOF 는 앱이 연결을 버렸다는 뜻이다: 게스트의 연결도 놓는다. 한쪽만 닫기가 필요하면 framed 를 쓴다.
func toGuest(c *conn, to stream) {
	if _, err := copyBytes(to, c); err != nil {
		// 게스트가 받기를 그만두었어도 보내던 것은 마저 앱에 가야 한다 (다 읽지 않고 답부터 주는 서버)
		copyBytes(io.Discard, c)
	}
	c.Close()
	finish(to)
}

// toAppFramed 와 toGuestFramed 는 같은 일을 틀에 싸서 한다. 어느 쪽이든 제 보내기만 끝낼 수 있다.
func toAppFramed(c *conn, from stream) {
	out := &frameWriter{w: c}
	if readErr, writeErr := out.pump(frameStdout, from); readErr != nil || writeErr != nil {
		c.Close() // 끝 틀 없이 끊긴 것으로 앱이 안다
		return
	}
	out.empty(frameEnd)
	c.CloseWrite()
}

func toGuestFramed(c *conn, to stream) {
	if _, err := copyBytes(to, newFrameBody(c)); err == nil {
		to.CloseWrite()
	}
	// 앱은 양쪽이 다 끝나면 닫는다. 그때까지 게스트가 마저 보낸다
	copyBytes(io.Discard, c)
	c.Close()
	finish(to)
}
