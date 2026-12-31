package main

import (
	"net"
	"os"
	"syscall"
	"unsafe"
)

const (
	afVsock = 40
	cidAny  = 0xffffffff
	cidHost = 2
)

// sockaddrVM 은 커널의 struct sockaddr_vm.
type sockaddrVM struct {
	family, reserved uint16
	port, cid        uint32
	flags            uint8
	zero             [3]uint8
}

// listener 는 앱의 연결이 오는 곳이다.
type listener interface {
	accept() (stream, error)
}

// vsockListener 는 호스트(CID 2)에서 온 연결만 준다.
type vsockListener struct{ f *os.File }

func listenVsock(port uint32) (listener, error) {
	fd, err := syscall.Socket(afVsock, syscall.SOCK_STREAM|syscall.SOCK_CLOEXEC|syscall.SOCK_NONBLOCK, 0)
	if err != nil {
		return nil, os.NewSyscallError("vsock socket", err)
	}
	a := sockaddrVM{family: afVsock, port: port, cid: cidAny}
	if _, _, e := syscall.Syscall(syscall.SYS_BIND, uintptr(fd), uintptr(unsafe.Pointer(&a)), unsafe.Sizeof(a)); e != 0 {
		syscall.Close(fd)
		return nil, os.NewSyscallError("vsock bind", e)
	}
	if err := syscall.Listen(fd, syscall.SOMAXCONN); err != nil {
		syscall.Close(fd)
		return nil, os.NewSyscallError("vsock listen", err)
	}
	return &vsockListener{os.NewFile(uintptr(fd), "vsock")}, nil
}

func (l *vsockListener) accept() (stream, error) {
	rc, err := l.f.SyscallConn()
	if err != nil {
		return nil, err
	}
	for {
		var fd uintptr
		var e syscall.Errno
		var a sockaddrVM
		err := rc.Read(func(on uintptr) bool {
			size := uint32(unsafe.Sizeof(a))
			fd, _, e = syscall.Syscall6(syscall.SYS_ACCEPT4, on, uintptr(unsafe.Pointer(&a)), uintptr(unsafe.Pointer(&size)),
				syscall.SOCK_CLOEXEC|syscall.SOCK_NONBLOCK, 0, 0)
			return e != syscall.EAGAIN
		})
		if err != nil {
			return nil, err
		}
		if e == syscall.EINTR || e == syscall.ECONNABORTED {
			continue
		}
		if e != 0 {
			return nil, os.NewSyscallError("vsock accept", e)
		}
		if a.cid != cidHost {
			syscall.Close(int(fd))
			continue
		}
		return &vsockConn{os.NewFile(fd, "vsock")}, nil
	}
}

type vsockConn struct{ *os.File }

func (c *vsockConn) CloseWrite() error {
	return withFd(c.File, func(fd uintptr) syscall.Errno {
		_, _, e := syscall.Syscall(syscall.SYS_SHUTDOWN, fd, syscall.SHUT_WR, 0)
		return e
	})
}

// netListener 는 시험의 TCP 와 게스트 안의 유닉스 소켓.
type netListener struct{ net.Listener }

func (l netListener) accept() (stream, error) {
	c, err := l.Accept()
	if err != nil {
		return nil, err
	}
	return c.(stream), nil
}
