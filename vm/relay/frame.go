package main

import (
	"encoding/binary"
	"errors"
	"io"
	"sync"
)

// 틀의 종류 (docs/avf/PROTOCOL.md "틀"). 번호를 바꾸면 자바 쪽 Frames 도 같이 바꾼다.
const (
	frameStdin  = 0
	frameStdout = 1
	frameStderr = 2
	frameSize   = 3
	frameSignal = 4
	frameExit   = 5
	frameEnd    = 6
	frameWindow = 7
)

const (
	frameHeader = 5
	maxFrame    = 64 << 10 // 내용의 상한
	// 앱이 답(frameWindow) 없이 보낼 수 있는 입력의 양. 이만큼은 relay 가 쥐므로, 입력을 읽지 않는 프로그램에게도
	// 뒤따르는 창 크기와 신호가 늘 닿는다
	stdinWindow = 256 << 10
)

var errBadFrame = errors.New("bad frame")

// readFrame 은 틀 하나를 buf 에 읽는다. 돌려준 내용은 다음에 buf 를 쓸 때까지만 산다. buf 는 maxFrame 이상.
func readFrame(r io.Reader, buf []byte) (kind byte, body []byte, err error) {
	var h [frameHeader]byte
	if _, err = io.ReadFull(r, h[:]); err != nil {
		return 0, nil, err
	}
	n := binary.LittleEndian.Uint32(h[1:])
	if n > maxFrame {
		return 0, nil, errBadFrame
	}
	if _, err = io.ReadFull(r, buf[:n]); err != nil {
		if err == io.EOF {
			err = io.ErrUnexpectedEOF
		}
		return 0, nil, err
	}
	return h[0], buf[:n], nil
}

// frameWriter 는 여러 고루틴이 틀을 섞이지 않게 쓰는 길이다.
type frameWriter struct {
	mu sync.Mutex
	w  io.Writer
}

// send 는 틀 하나를 쓴다. buf 의 앞 frameHeader 바이트는 머리 자리이고 내용은 그 뒤 n 바이트다 (한 번에 쓰려고).
func (f *frameWriter) send(kind byte, buf []byte, n int) error {
	buf[0] = kind
	binary.LittleEndian.PutUint32(buf[1:], uint32(n))
	f.mu.Lock()
	defer f.mu.Unlock()
	_, err := f.w.Write(buf[:frameHeader+n])
	return err
}

func (f *frameWriter) number(kind byte, v uint32) error {
	var b [frameHeader + 4]byte
	binary.LittleEndian.PutUint32(b[frameHeader:], v)
	return f.send(kind, b[:], 4)
}

func (f *frameWriter) empty(kind byte) error {
	var b [frameHeader]byte
	return f.send(kind, b[:], 0)
}

// pump 는 읽히는 대로 틀로 보낸다. 읽기가 끝난 까닭(EOF 는 nil)과 쓰기가 막힌 까닭을 갈라 돌려준다.
func (f *frameWriter) pump(kind byte, r io.Reader) (readErr, writeErr error) {
	buf := make([]byte, frameHeader+maxFrame)
	for {
		n, err := r.Read(buf[frameHeader:])
		if n > 0 {
			if werr := f.send(kind, buf, n); werr != nil {
				return nil, werr
			}
		}
		if err == io.EOF {
			return nil, nil
		}
		if err != nil {
			return err, nil
		}
	}
}

// frameBody 는 틀로 온 입력(frameStdin … frameEnd)을 이어진 바이트로 읽는다. 끝 틀 없이 끊기면 io.ErrUnexpectedEOF.
type frameBody struct {
	r    io.Reader
	buf  []byte
	left []byte
	done bool
}

func newFrameBody(r io.Reader) *frameBody { return &frameBody{r: r, buf: make([]byte, maxFrame)} }

func (b *frameBody) Read(p []byte) (int, error) {
	for len(b.left) == 0 {
		if b.done {
			return 0, io.EOF
		}
		kind, body, err := readFrame(b.r, b.buf)
		switch {
		case err == io.EOF:
			return 0, io.ErrUnexpectedEOF
		case err != nil:
			return 0, err
		case kind == frameEnd:
			b.done = true
		case kind == frameStdin:
			b.left = body
		}
	}
	n := copy(p, b.left)
	b.left = b.left[n:]
	return n, nil
}
