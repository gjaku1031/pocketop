package main

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/netip"
	"os"
	"os/exec"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
	"unsafe"
)

// 우분투가 밖으로 거는 길. 보통은 안드로이드의 테더링으로 바로 나간다. 폰에 VPN 이 켜진 동안은 바로 나가는 길을 막고, 커널이 여기로 돌려 준
// 연결을 앱에 넘긴다: 앱이 대신 연 연결에는 폰의 VPN 이 걸린다 (docs/avf/DESIGN.md "폰의 VPN").

// netPort 는 돌려 받은 것을 듣는 포트다. 앱은 1024 아래를 폰에 열지 않으므로 폰의 다른 앱에 보이지 않는다
const netPort = 970

// netCall 은 앱을 부르는 이름이다. 부른 뒤 첫 줄이 무엇을 바라는지다: {"to":"192.0.2.7","port":443} 이나 {"dns":<뒤에 오는 물음의 바이트 수>}
const netCall = "net"

const (
	dnsWait  = 12 * time.Second // 안드로이드는 서버마다 5초를 기다리고 다음 것에 묻는다
	dnsMost  = 256              // 한꺼번에 묻는 이름
	maxQuery = 65535
)

const outTable = "pocketop_out"

type netMode struct {
	Via    string // direct: 바로, app: 앱이 대신, none: 아무 데도
	V4, V6 bool   // app 에서, 앱이 그 주소로 나갈 수 있는지
}

// rules 는 그 길의 nft 규칙이다. 우리 표 하나를 통째로 바꾸므로 바뀌는 사이에 새지 않는다.
func (m netMode) rules() (string, error) {
	const table = "table inet " + outTable
	clear := table + "\ndelete " + table + "\n"
	switch m.Via {
	case "direct":
		return clear, nil
	case "none":
		m.V4, m.V6 = false, false
	case "app":
	default:
		return "", failf("bad-request", "via %q", m.Via)
	}
	// 우분투 안으로 돌린 것(fib daddr type local)은 두고, 못 가는 주소는 바로 안 된다고 답한다: 브라우저가 곧 다른 주소로 해 본다. 갈 수 있는 것만 여기로 돌린다
	var turn strings.Builder
	for _, f := range []struct {
		name string
		ok   bool
	}{{"ipv4", m.V4}, {"ipv6", m.V6}} {
		if f.ok {
			fmt.Fprintf(&turn, "\t\tmeta nfproto %s meta l4proto tcp redirect to :%d\n", f.name, netPort)
			fmt.Fprintf(&turn, "\t\tmeta nfproto %s meta l4proto udp redirect to :%d\n", f.name, udpPort)
		}
	}
	names := ""
	if m.Via == "app" {
		names = "\t\tudp dport { 67, 547 } return comment \"DHCP\"\n\t\tfib daddr type { broadcast, multicast } return\n" + fmt.Sprintf("\t\tudp dport 53 redirect to :%d\n\t\ttcp dport 53 redirect to :%d\n", netPort, netPort)
	}
	return clear + table + ` {
	chain turn {
` + names + turn.String() + `	}
	chain mine {
		type nat hook output priority -110; policy accept;
		oifname "en*" jump turn
		oifname "eth*" jump turn
	}
	# 컨테이너에서 나가는 것. 우분투 안의 주소로 가는 것은 그대로 둔다
	chain theirs {
		type nat hook prerouting priority -110; policy accept;
		iifname "en*" return
		iifname "eth*" return
		fib daddr type local return
		fib daddr oifname "en*" jump turn
		fib daddr oifname "eth*" jump turn
	}
	chain stop {
		fib daddr type local return comment "위에서 돌린 것. 나가는 장치의 이름은 돌리기 전의 것이 보인다"
		udp sport 68 udp dport 67 return comment "DHCP"
		udp sport 546 udp dport 547 return comment "DHCPv6"
		icmpv6 type { nd-router-solicit, nd-neighbor-solicit, nd-neighbor-advert, mld-listener-report, mld2-listener-report } return
		ip ttl 1 icmp type echo-request return comment "pocketop-net-check: 게이트웨이까지만 간다"
		meta l4proto tcp reject with tcp reset
		reject with icmpx no-route
	}
	chain out {
		type filter hook output priority 10; policy accept;
		oifname "en*" jump stop
		oifname "eth*" jump stop
	}
	chain through {
		type filter hook forward priority 10; policy accept;
		oifname "en*" jump stop
		oifname "eth*" jump stop
	}
}
`, nil
}

// outward 는 밖으로 가는 길을 쥔다.
type outward struct {
	calls *calls
	nft   func(rules string) error

	mu     sync.Mutex
	opened bool
	flows  []*udpFlows
	now    string // 지금 서 있어야 하는 규칙. 바로 나가는 길이면 빈 것
}

const nftPath = "/usr/sbin/nft"

func runNft(rules string) error {
	c := exec.Command(nftPath, "-f", "-")
	c.Stdin = strings.NewReader(rules)
	if b, err := c.CombinedOutput(); err != nil {
		return fmt.Errorf("nft: %w: %s", err, bytes.TrimSpace(b))
	}
	return nil
}

// openNet 은 길을 바꾼다. 앱이 끊겨도 마지막으로 정한 길로 남는다: 앱이 죽었다고 VPN 을 비켜 나가면 안 된다.
func openNet(r *relay, c *conn, head []byte) error {
	var m netMode
	if err := parse(head, &m); err != nil {
		return err
	}
	if err := r.out.set(m); err != nil {
		return err
	}
	return c.writeLine(okLine{true})
}

// holdNet 은 명령 `pocketop-relay hold` 다: 앱이 길을 정해 줄 때까지 아무 데도 나가지 못하게 한다. 부팅 때 네트워크보다 먼저 돈다.
func holdNet() error {
	rules, err := netMode{Via: "none"}.rules()
	if err != nil {
		return err
	}
	return runNft(heldMark(rules))
}

// heldMark 는 앱이 아직 말하지 않아 막은 것이라고 표에 적는다. 안드로이드가 막아서 앱이 none 이라 한 것과 가려, 까닭을 보일 때 쓴다 (pocketop-install).
func heldMark(rules string) string {
	return strings.Replace(rules, "table inet "+outTable+" {\n", "table inet "+outTable+" {\n\tcomment \"held\"\n", 1)
}

func (o *outward) set(m netMode) error {
	rules, err := m.rules()
	if err != nil {
		return err
	}
	if _, err := os.Stat(nftPath); err != nil {
		if m.Via == "direct" { // 막은 적도 없다. 우분투를 처음 까는 동안이다
			return nil
		}
		return failf("failed", "nftables is not installed yet")
	}
	o.mu.Lock()
	defer o.mu.Unlock()
	if m.Via == "app" && !o.opened {
		if err := o.listen(); err != nil {
			return err
		}
		o.opened = true
	}
	if err := o.nft(rules); err != nil {
		return err
	}
	if o.now = rules; m.Via == "direct" {
		o.now = ""
	}
	o.forgetFlows()
	go exec.Command("resolvectl", "flush-caches").Run() // 앞의 길에서 푼 이름은 이 길의 답과 다를 수 있다
	log.Printf("outgoing connections: %s (IPv4 %v, IPv6 %v)", m.Via, m.V4, m.V6)
	return nil
}

// guard 는 relay 가 뜰 때 부른다. 이미 서 있는 우리 표가 있으면(부팅 때 막아 둔 것, 앞의 relay 가 세운 것) 앱이 길을 말하기 전에도 지킨다.
func (o *outward) guard() {
	s, err := listenTables()
	if err != nil {
		log.Printf("net: cannot watch nftables: %v", err)
		return
	}
	o.mu.Lock()
	if b, err := exec.Command(nftPath, "list", "table", "inet", outTable).Output(); err == nil && o.now == "" {
		o.now = string(b)
	}
	o.mu.Unlock()
	go o.watch(s)
}

// watch 는 우리 표가 사라지면 바로 다시 세운다: `nft flush ruleset` 이나 우분투의 nftables.service 가 다시 뜨는 것은 남의 표까지 모두 지운다.
func (o *outward) watch(s int) {
	defer syscall.Close(s)
	for {
		gone, err := tableGone(s, outTable)
		if err != nil {
			log.Printf("net: %v", err)
			time.Sleep(100 * time.Millisecond)
		}
		if gone || err != nil { // 알림이 넘쳐 놓쳤을 수도 있다
			o.restore()
		}
	}
}

// restore 는 있어야 할 표가 없으면 세운다. 우리가 표를 통째로 바꿀 때도 지웠다는 알림이 오므로 있는지부터 본다.
func (o *outward) restore() {
	o.mu.Lock()
	defer o.mu.Unlock()
	if o.now == "" || exec.Command(nftPath, "list", "table", "inet", outTable).Run() == nil {
		return
	}
	if err := o.nft(o.now); err != nil {
		log.Printf("net: %v", err)
		return
	}
	o.forgetFlows()
	log.Print("outgoing connections: something removed our rules, restored them")
}

func (o *outward) listen() error {
	at := ":" + strconv.Itoa(netPort) // 컨테이너의 것은 그쪽 다리의 주소로 돌아온다
	t, err := net.Listen("tcp", at)
	if err != nil {
		return err
	}
	var turned []*net.UDPConn
	for _, at := range []struct {
		family string
		port   int
	}{{"udp4", netPort}, {"udp6", netPort}, {"udp4", udpPort}, {"udp6", udpPort}} {
		u, err := listenTurned(at.family, at.port)
		if err != nil {
			t.Close()
			for _, u := range turned {
				u.Close()
			}
			return err
		}
		turned = append(turned, u)
	}
	go func() {
		for {
			g, err := t.Accept()
			if err != nil {
				log.Printf("net: %v", err)
				time.Sleep(100 * time.Millisecond) // fd 가 모자란 것
				continue
			}
			go o.serveTCP(g.(*net.TCPConn))
		}
	}()
	busy := make(chan struct{}, dnsMost)
	for _, u := range turned[:2] {
		go o.serveUDP(u, busy)
	}
	for _, u := range turned[2:] {
		s := &udpFlows{u: u, all: map[netip.AddrPort]*udpFlow{}}
		o.flows = append(o.flows, s)
		go s.serve(o)
	}
	// 짝을 우리가 먼저 놓아야 한다. 커널이 먼저 잊으면 같은 자리에서 온 것이 다른 곳으로 가려던 것일 수 있다
	for _, name := range []string{"nf_conntrack_udp_timeout", "nf_conntrack_udp_timeout_stream"} {
		if err := os.WriteFile("/proc/sys/net/netfilter/"+name, []byte("180"), 0); err != nil {
			log.Printf("net: %v", err)
		}
	}
	return nil
}

// listenTurned 는 돌려 받은 UDP 를 듣는다. 보낸 것이 온 주소로 답해야 커널이 제 짝으로 알아보므로 그 주소를 함께 받는다 (IP_PKTINFO).
func listenTurned(family string, port int) (*net.UDPConn, error) {
	u, err := net.ListenUDP(family, &net.UDPAddr{Port: port})
	if err != nil {
		return nil, err
	}
	raw, err := u.SyscallConn()
	if err == nil {
		e := raw.Control(func(fd uintptr) {
			if family == "udp4" {
				err = syscall.SetsockoptInt(int(fd), syscall.SOL_IP, syscall.IP_PKTINFO, 1)
			} else {
				err = syscall.SetsockoptInt(int(fd), syscall.SOL_IPV6, syscall.IPV6_RECVPKTINFO, 1)
			}
		})
		if err == nil {
			err = e
		}
	}
	if err != nil {
		u.Close()
		return nil, err
	}
	return u, nil
}

var errNoApp = errors.New("the app is not answering")

// ask 는 앱을 불러 바라는 것을 말하고, 앱이 답하기 시작하면 fn 에 그 연결을 준다. fn 이 끝나면 돌아온다.
func (o *outward) ask(want any, more []byte, fn func(app *conn)) error {
	line, err := json.Marshal(want)
	if err != nil {
		return err
	}
	line = append(append(line, '\n'), more...)
	for {
		app := o.calls.take(netCall)
		if app == nil {
			return errNoApp
		}
		err := app.writeLine(callLine{netCall, 0, 0})
		if err == nil {
			_, err = (&frameWriter{w: app.conn}).pump(frameStdout, bytes.NewReader(line))
		}
		if err != nil {
			app.then <- nil // 막 죽은 연결이었다. 다음 것으로
			continue
		}
		done := make(chan struct{})
		app.then <- func(c *conn) {
			defer close(done)
			fn(c)
		}
		<-done
		return nil
	}
}

func (o *outward) serveTCP(g *net.TCPConn) {
	defer g.Close()
	to, err := originalDst(g)
	if err != nil || to.Port == netPort && (to.IP.IsLoopback() || to.IP.Equal(g.LocalAddr().(*net.TCPAddr).IP)) {
		return // 돌려진 것이 아니라 바로 붙었다
	}
	if to.Port == 53 {
		o.serveNames(g)
		return
	}
	broken := true
	err = o.ask(map[string]any{"to": to.IP.String(), "port": to.Port}, nil, func(app *conn) {
		in := newConn(framedStream{app, newFrameBody(app)})
		if !agreed(in) {
			return
		}
		sent := make(chan struct{})
		go func() {
			defer close(sent)
			toAppFramed(app, g)
		}()
		if _, err := copyBytes(g, in); err != nil {
			app.Close()
			g.SetReadDeadline(time.Now()) // 보내던 쪽도 그만둔다
		} else {
			g.CloseWrite()
			broken = false
		}
		<-sent
	})
	if err != nil {
		log.Printf("net: %v", err)
	}
	if broken {
		g.SetLinger(0) // 거절되거나 끊긴 것이 다 받은 것으로 보이지 않게
	}
}

// agreed 는 앱이 걸었다고 답했는지다.
func agreed(app *conn) bool {
	line, err := app.readLine(maxHead)
	var reply okLine
	return err == nil && json.Unmarshal(line, &reply) == nil && reply.OK
}

// framedStream 은 틀을 풀어 읽는 연결이다. 줄을 읽은 뒤의 바이트까지 한 번에 다루려고 둔다.
type framedStream struct {
	*conn
	body *frameBody
}

func (s framedStream) Read(p []byte) (int, error) { return s.body.Read(p) }

// resolve 는 DNS 의 물음 하나를 그대로 앱에 묻고 답을 그대로 받는다. 안드로이드의 해석기가 답하므로 VPN 의 이름도 풀린다.
func (o *outward) resolve(query []byte) ([]byte, error) {
	if len(query) < 12 {
		return nil, io.ErrUnexpectedEOF
	}
	var answer []byte
	var err error
	if e := o.ask(map[string]any{"dns": len(query)}, query, func(app *conn) {
		app.SetReadDeadline(time.Now().Add(dnsWait))
		answer, err = io.ReadAll(io.LimitReader(newFrameBody(app), maxQuery))
	}); e != nil {
		return nil, e
	}
	if err == nil && len(answer) < 12 {
		err = io.ErrUnexpectedEOF
	}
	if err != nil {
		return nil, err
	}
	copy(answer[:2], query[:2])
	return answer, nil
}

func (o *outward) serveUDP(u *net.UDPConn, busy chan struct{}) {
	for {
		b, about := make([]byte, 4096), make([]byte, 64)
		n, size, _, from, err := u.ReadMsgUDPAddrPort(b, about)
		if err != nil {
			log.Printf("net: %v", err)
			time.Sleep(100 * time.Millisecond)
			continue
		}
		select {
		case busy <- struct{}{}:
		default:
			continue // 물은 쪽이 다시 묻는다
		}
		go func() {
			defer func() { <-busy }()
			answer, err := o.resolve(b[:n])
			if err != nil {
				answer = refuse(b[:n])
			} else if len(answer) > udpSize(b[:n]) {
				answer = truncate(b[:n])
			}
			if answer != nil {
				u.WriteMsgUDPAddrPort(answer, sameWay(about[:size]), from)
			}
		}()
	}
}

// sameWay 는 물음이 온 주소에서 답하게 하는 말이다. 받은 것을 그대로 돌려주되 장치는 비워 커널이 고르게 한다.
func sameWay(about []byte) []byte {
	all, err := syscall.ParseSocketControlMessage(about)
	if err != nil {
		return nil
	}
	for _, m := range all {
		switch {
		case m.Header.Level == syscall.SOL_IP && m.Header.Type == syscall.IP_PKTINFO:
			clear(m.Data[:4]) // struct in_pktinfo: 장치, 우리 주소, 온 주소
			return about
		case m.Header.Level == syscall.SOL_IPV6 && m.Header.Type == syscall.IPV6_PKTINFO:
			clear(m.Data[16:20]) // struct in6_pktinfo: 주소, 장치
			return about
		}
	}
	return nil
}

// serveNames 는 TCP 로 온 DNS 다. 물음과 답마다 앞에 길이 2바이트가 붙는다 (RFC 1035 4.2.2).
func (o *outward) serveNames(g *net.TCPConn) {
	defer g.Close()
	for {
		g.SetReadDeadline(time.Now().Add(time.Minute))
		var size [2]byte
		if _, err := io.ReadFull(g, size[:]); err != nil {
			return
		}
		q := make([]byte, binary.BigEndian.Uint16(size[:]))
		if _, err := io.ReadFull(g, q); err != nil {
			return
		}
		a, err := o.resolve(q)
		if err != nil {
			if a = refuse(q); a == nil {
				return
			}
		}
		if _, err := g.Write(append(binary.BigEndian.AppendUint16(nil, uint16(len(a))), a...)); err != nil {
			return
		}
	}
}

// question 은 물음에서 머리와 물은 이름만 남긴다. DNS 가 아니면 nil.
func question(q []byte) []byte {
	if len(q) < 12 || binary.BigEndian.Uint16(q[4:]) != 1 {
		return nil
	}
	i := 12
	for i < len(q) && q[i] != 0 {
		if q[i]&0xc0 != 0 {
			return nil
		}
		i += int(q[i]) + 1
	}
	if i+5 > len(q) {
		return nil
	}
	b := append([]byte(nil), q[:i+5]...)
	b[2] |= 0x80 // 답이다
	copy(b[6:12], make([]byte, 6))
	return b
}

// refuse 는 "지금은 답할 수 없다"(SERVFAIL). 물은 쪽이 한도까지 기다리지 않게 한다.
func refuse(q []byte) []byte {
	b := question(q)
	if b != nil {
		b[3] = 0x80 | 2
	}
	return b
}

// truncate 는 "잘렸으니 TCP 로 다시 물어라".
func truncate(q []byte) []byte {
	b := question(q)
	if b != nil {
		b[2] |= 2
		b[3] = 0x80
	}
	return b
}

// udpSize 는 물은 쪽이 UDP 로 받겠다고 한 크기다: EDNS 의 OPT(빈 이름, 형 41)의 클래스 칸. 없으면 512.
func udpSize(q []byte) int {
	head := question(q)
	if head == nil {
		return 512
	}
	if rest := q[len(head):]; len(rest) >= 11 && rest[0] == 0 && binary.BigEndian.Uint16(rest[1:]) == 41 {
		return max(512, int(binary.BigEndian.Uint16(rest[3:])))
	}
	return 512
}

// originalDst 는 커널이 돌리기 전에 가려던 곳이다 (SO_ORIGINAL_DST).
func originalDst(c *net.TCPConn) (*net.TCPAddr, error) {
	const original = 80 // IPv4 와 IPv6 가 같은 번호
	raw, err := c.SyscallConn()
	if err != nil {
		return nil, err
	}
	level, size := syscall.SOL_IP, uint32(syscall.SizeofSockaddrInet4)
	if c.LocalAddr().(*net.TCPAddr).IP.To4() == nil {
		level, size = syscall.SOL_IPV6, syscall.SizeofSockaddrInet6
	}
	var b [syscall.SizeofSockaddrInet6]byte
	var e syscall.Errno
	if err := raw.Control(func(fd uintptr) {
		_, _, e = syscall.Syscall6(syscall.SYS_GETSOCKOPT, fd, uintptr(level), original, uintptr(unsafe.Pointer(&b)), uintptr(unsafe.Pointer(&size)), 0)
	}); err != nil {
		return nil, err
	}
	if e != 0 {
		return nil, os.NewSyscallError("getsockopt", e)
	}
	a := &net.TCPAddr{Port: int(binary.BigEndian.Uint16(b[2:]))}
	if level == syscall.SOL_IP {
		a.IP = net.IP(b[4:8])
	} else {
		a.IP = net.IP(b[8:24])
	}
	return a, nil
}
