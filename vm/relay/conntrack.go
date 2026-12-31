package main

import (
	"encoding/binary"
	"net/netip"
	"os"
	"syscall"
)

// 커널에 netlink 로 묻는 것. 앞은 연결 추적에 묻고 지우는 것 (ctnetlink), 끝은 nftables 의 표가 지워지는 것을 듣는 것이다.
// TCP 는 SO_ORIGINAL_DST 로 묻지만 UDP 에는 그런 것이 없다.

const (
	netlinkNetfilter = 12
	ctNew            = 1 << 8 // NFNL_SUBSYS_CTNETLINK
	ctGet            = 1<<8 | 1
	ctDelete         = 1<<8 | 2

	ctOrig, ctReply     = 1, 2 // CTA_TUPLE_…
	ctIP, ctProto       = 1, 2 // CTA_TUPLE_IP, CTA_TUPLE_PROTO
	ctV4Src, ctV4Dst    = 1, 2
	ctV6Src, ctV6Dst    = 3, 4
	ctNumber            = 1 // CTA_PROTO_…
	ctSrcPort, ctToPort = 2, 3
	nested              = 1 << 15
)

// tuple 은 UDP 의 한 방향이다.
type tuple struct{ from, to netip.AddrPort }

func attr(kind uint16, body ...byte) []byte {
	b := binary.NativeEndian.AppendUint16(nil, uint16(4+len(body)))
	b = append(binary.NativeEndian.AppendUint16(b, kind), body...)
	return append(b, make([]byte, -len(b)&3)...)
}

func (t tuple) attr(kind uint16) []byte {
	src, dst := uint16(ctV4Src), uint16(ctV4Dst)
	if t.from.Addr().Is6() {
		src, dst = ctV6Src, ctV6Dst
	}
	ip := append(attr(src, t.from.Addr().AsSlice()...), attr(dst, t.to.Addr().AsSlice()...)...)
	proto := attr(ctNumber, syscall.IPPROTO_UDP)
	proto = append(proto, attr(ctSrcPort, binary.BigEndian.AppendUint16(nil, t.from.Port())...)...)
	proto = append(proto, attr(ctToPort, binary.BigEndian.AppendUint16(nil, t.to.Port())...)...)
	return attr(kind|nested, append(attr(ctIP|nested, ip...), attr(ctProto|nested, proto...)...)...)
}

// attrs 는 이어진 칸들을 번호로 나눈다.
func attrs(b []byte) map[uint16][]byte {
	m := map[uint16][]byte{}
	for len(b) >= 4 {
		n := int(binary.NativeEndian.Uint16(b))
		if n < 4 || n > len(b) {
			break
		}
		m[binary.NativeEndian.Uint16(b[2:])&0x3fff] = b[4:n]
		b = b[min(len(b), (n+3)&^3):]
	}
	return m
}

// readTuple 은 UDP 의 것만 읽는다.
func readTuple(b []byte) (t tuple, ok bool) {
	all := attrs(b)
	ip, proto := attrs(all[ctIP]), attrs(all[ctProto])
	src, dst := ip[ctV4Src], ip[ctV4Dst]
	if src == nil {
		src, dst = ip[ctV6Src], ip[ctV6Dst]
	}
	from, ok1 := netip.AddrFromSlice(src)
	to, ok2 := netip.AddrFromSlice(dst)
	number, p, q := proto[ctNumber], proto[ctSrcPort], proto[ctToPort]
	if !ok1 || !ok2 || len(number) != 1 || number[0] != syscall.IPPROTO_UDP || len(p) != 2 || len(q) != 2 {
		return t, false
	}
	return tuple{netip.AddrPortFrom(from, binary.BigEndian.Uint16(p)), netip.AddrPortFrom(to, binary.BigEndian.Uint16(q))}, true
}

// conntrack 은 하나를 묻고 답마다 fn 에 그 칸들을 준다. body 가 비면 그 가족의 모두다 (ctGet 만).
func conntrack(kind uint16, v6 bool, body []byte, fn func(map[uint16][]byte)) error {
	s, err := syscall.Socket(syscall.AF_NETLINK, syscall.SOCK_RAW|syscall.SOCK_CLOEXEC, netlinkNetfilter)
	if err != nil {
		return os.NewSyscallError("socket", err)
	}
	defer syscall.Close(s)
	syscall.SetsockoptTimeval(s, syscall.SOL_SOCKET, syscall.SO_RCVTIMEO, &syscall.Timeval{Sec: 2})
	flags := uint16(syscall.NLM_F_REQUEST | syscall.NLM_F_ACK)
	if body == nil {
		flags = syscall.NLM_F_REQUEST | syscall.NLM_F_DUMP
	}
	family := byte(syscall.AF_INET)
	if v6 {
		family = syscall.AF_INET6
	}
	b := binary.NativeEndian.AppendUint32(nil, uint32(20+len(body)))
	b = binary.NativeEndian.AppendUint16(b, kind)
	b = binary.NativeEndian.AppendUint16(b, flags)
	b = append(b, make([]byte, 8)...) // 차례와 보낸 이. 소켓마다 하나만 묻는다
	b = append(b, family, 0, 0, 0)    // struct nfgenmsg
	b = append(b, body...)
	if err := syscall.Sendto(s, b, 0, &syscall.SockaddrNetlink{Family: syscall.AF_NETLINK}); err != nil {
		return os.NewSyscallError("sendto", err)
	}
	in := make([]byte, 64<<10)
	for {
		n, _, err := syscall.Recvfrom(s, in, 0)
		if err != nil {
			return os.NewSyscallError("recvfrom", err)
		}
		all, err := syscall.ParseNetlinkMessage(in[:n])
		if err != nil {
			return err
		}
		for _, m := range all {
			switch m.Header.Type {
			case syscall.NLMSG_DONE:
				return nil
			case syscall.NLMSG_ERROR: // 0 이면 다 됐다는 답이다
				if e := -int32(binary.NativeEndian.Uint32(m.Data)); e != 0 {
					return syscall.Errno(e)
				}
				return nil
			case ctNew:
				if fn != nil && len(m.Data) > 4 {
					fn(attrs(m.Data[4:]))
				}
			}
		}
	}
}

// wanted 는 돌려져 온 것이 가려던 곳이다. here 는 온 자리(127.0.0.1:971), from 은 보낸 쪽.
func wanted(here, from netip.AddrPort) (to netip.AddrPort, err error) {
	err = conntrack(ctGet, from.Addr().Is6(), tuple{here, from}.attr(ctReply), func(m map[uint16][]byte) {
		if t, ok := readTuple(m[ctOrig]); ok {
			to = t.to
		}
	})
	if err == nil && !to.IsValid() {
		err = syscall.ENOENT
	}
	return to, err
}

// forget 은 커널이 그 짝을 잊게 한다. 다음 것은 지금의 규칙대로 새 길을 간다.
func forget(here, from netip.AddrPort) {
	conntrack(ctDelete, from.Addr().Is6(), tuple{here, from}.attr(ctReply), nil)
}

// forgetAll 은 UDP 의 짝을 모두 잊게 한다. 규칙은 짝이 처음 생길 때만 보므로, 길을 바꾼 뒤에도 이어 보내는 프로그램은 옛 길에 남는다.
func forgetAll() {
	for _, v6 := range []bool{false, true} {
		var all []tuple
		conntrack(ctGet, v6, nil, func(m map[uint16][]byte) {
			if t, ok := readTuple(m[ctOrig]); ok {
				all = append(all, t)
			}
		})
		for _, t := range all {
			conntrack(ctDelete, v6, t.attr(ctOrig), nil)
		}
	}
}

// listenTables 는 nftables 가 바뀌는 것을 듣는 소켓을 연다.
func listenTables() (int, error) {
	const group = 7 // NFNLGRP_NFTABLES
	s, err := syscall.Socket(syscall.AF_NETLINK, syscall.SOCK_RAW|syscall.SOCK_CLOEXEC, netlinkNetfilter)
	if err != nil {
		return -1, os.NewSyscallError("socket", err)
	}
	if err := syscall.Bind(s, &syscall.SockaddrNetlink{Family: syscall.AF_NETLINK, Groups: 1 << (group - 1)}); err != nil {
		syscall.Close(s)
		return -1, os.NewSyscallError("bind", err)
	}
	return s, nil
}

// tableGone 은 다음 알림 묶음을 기다려 그 표를 지운 것이 들어 있는지 답한다.
func tableGone(s int, table string) (bool, error) {
	const delTable, tableName = 10<<8 | 2, 1 // NFNL_SUBSYS_NFTABLES 의 NFT_MSG_DELTABLE, NFTA_TABLE_NAME
	in := make([]byte, 64<<10)
	for {
		n, _, err := syscall.Recvfrom(s, in, 0)
		if err == syscall.EINTR {
			continue
		}
		if err != nil {
			return false, os.NewSyscallError("recvfrom", err)
		}
		all, err := syscall.ParseNetlinkMessage(in[:n])
		if err != nil {
			return false, err
		}
		for _, m := range all {
			if m.Header.Type == delTable && len(m.Data) > 4 && string(attrs(m.Data[4:])[tableName]) == table+"\x00" {
				return true, nil
			}
		}
	}
}
