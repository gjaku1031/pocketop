package main

import (
	"fmt"
	"os"
	"syscall"
)

const (
	iocPtyNumber = 0x80045430 // TIOCGPTN
	iocPtyLock   = 0x40045431 // TIOCSPTLCK
	iutf8        = 0x4000
)

// winsize 는 커널의 struct winsize. 틀 frameSize 의 차례는 칸·줄이라 이것과 다르다.
type winsize struct{ rows, cols, xpixel, ypixel uint16 }

// openPty 는 새 pty 의 양쪽을 연다. 터미널 쪽의 주인은 a 로 바꾼다: tmux 나 gpg 는 /dev/pts/N 을 이름으로 다시 연다.
func openPty(a *account, size winsize) (master, tty *os.File, err error) {
	// O_NONBLOCK 이라야 Go 가 기다리는 스레드 없이 읽고, 닫기와 기한이 듣는다
	master, err = os.OpenFile("/dev/ptmx", os.O_RDWR|syscall.O_NOCTTY|syscall.O_NONBLOCK, 0)
	if err != nil {
		return nil, nil, err
	}
	defer func() {
		if err != nil {
			master.Close()
		}
	}()
	var number, unlock int32
	if err = ioctl(master, iocPtyLock, &unlock); err != nil {
		return nil, nil, err
	}
	if err = ioctl(master, iocPtyNumber, &number); err != nil {
		return nil, nil, err
	}
	if err = ioctl(master, syscall.TIOCSWINSZ, &size); err != nil {
		return nil, nil, err
	}
	tty, err = os.OpenFile(fmt.Sprintf("/dev/pts/%d", number), os.O_RDWR|syscall.O_NOCTTY, 0)
	if err != nil {
		return nil, nil, err
	}
	if !a.isSelf() {
		if err = tty.Chown(int(a.uid), -1); err != nil {
			tty.Close()
			return nil, nil, err
		}
	}
	// 줄 편집을 커널이 하는 프로그램에서도 지우기가 한글 한 글자를 지우게
	var t syscall.Termios
	if ioctl(tty, syscall.TCGETS, &t) == nil {
		t.Iflag |= iutf8
		ioctl(tty, syscall.TCSETS, &t)
	}
	return master, tty, nil
}
