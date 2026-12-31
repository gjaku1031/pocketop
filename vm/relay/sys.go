package main

import (
	"os"
	"syscall"
	"unsafe"
)

// 표준 라이브러리에 없는 커널 호출의 작은 모음. 바깥 모듈(golang.org/x/sys)을 들이지 않으려고 쓰는 것만 둔다.

// withFd 는 fd 를 빌려 쓴다. File.Fd() 는 fd 를 막히는 꼴로 바꿔 기한(deadline)과 닫기가 듣지 않게 되므로 쓰지 않는다.
func withFd(f *os.File, fn func(fd uintptr) syscall.Errno) error {
	rc, err := f.SyscallConn()
	if err != nil {
		return err
	}
	var e syscall.Errno
	if err := rc.Control(func(fd uintptr) { e = fn(fd) }); err != nil {
		return err
	}
	if e != 0 {
		return e
	}
	return nil
}

func ioctl[T any](f *os.File, request uintptr, arg *T) error {
	return withFd(f, func(fd uintptr) syscall.Errno {
		_, _, e := syscall.Syscall(syscall.SYS_IOCTL, fd, request, uintptr(unsafe.Pointer(arg)))
		return e
	})
}

// ioctlInt 는 숫자를 그대로 받는 ioctl 이다.
func ioctlInt(f *os.File, request, arg uintptr) error {
	return withFd(f, func(fd uintptr) syscall.Errno {
		_, _, e := syscall.Syscall(syscall.SYS_IOCTL, fd, request, arg)
		return e
	})
}
