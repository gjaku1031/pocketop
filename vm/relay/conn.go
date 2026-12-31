package main

import (
	"bufio"
	"encoding/json"
	"errors"
	"io"
	"time"
)

// stream 은 앱과의 연결이다. 가상 머신에서는 vsock, 시험에서는 TCP.
type stream interface {
	io.ReadWriteCloser
	CloseWrite() error
	SetReadDeadline(t time.Time) error
}

// 머리 한 줄의 상한. 환경 변수와 인자가 여기 다 들어간다 (리눅스의 인자 하나의 상한이 128KB)
const maxHead = 1 << 20

// 붙어 놓고 머리를 보내지 않는 연결을 기다리는 한도. 앱은 붙자마자 보낸다
const headWait = 10 * time.Second

// 끝난 연결의 상대가 닫기를 기다리는 한도. finish 를 본다
const linger = 10 * time.Second

// conn 은 줄로 시작해 날바이트로 이어지는 연결이다. 머리와 함께 온 바이트를 잃지 않도록 읽기는 늘 br 로 한다.
type conn struct {
	stream
	br *bufio.Reader
}

func newConn(s stream) *conn { return &conn{stream: s, br: bufio.NewReaderSize(s, 16<<10)} }

func (c *conn) Read(p []byte) (int, error) { return c.br.Read(p) }

var errLineTooLong = errors.New("line too long")

// readLine 은 줄바꿈까지 읽는다. 돌려주는 글에는 줄바꿈이 없다.
func (c *conn) readLine(max int) ([]byte, error) {
	var line []byte
	for {
		part, err := c.br.ReadSlice('\n')
		if len(line)+len(part) > max {
			return nil, errLineTooLong
		}
		line = append(line, part...)
		if err == nil {
			return line[:len(line)-1], nil
		}
		if err != bufio.ErrBufferFull {
			if err == io.EOF && len(line) > 0 {
				err = io.ErrUnexpectedEOF
			}
			return nil, err
		}
	}
}

// readHead 는 연결의 첫 줄을 읽는다.
func (c *conn) readHead() ([]byte, error) {
	c.SetReadDeadline(time.Now().Add(headWait))
	defer c.SetReadDeadline(time.Time{})
	return c.readLine(maxHead)
}

// writeLine 은 JSON 한 줄을 쓴다.
func (c *conn) writeLine(v any) error {
	b, err := json.Marshal(v)
	if err != nil {
		return err
	}
	_, err = c.Write(append(b, '\n'))
	return err
}

// finish 는 쓴 것이 상대에게 다 닿게 하고 닫는다. 읽지 않은 것이 남은 채 닫으면 커널이 연결을 되돌리고(RST),
// 상대는 아직 읽지 않은 우리 글까지 잃을 수 있다. 그래서 쓰기만 먼저 닫고, 상대가 닫을 때까지 들어오는 것을 버린다.
func finish(s stream) {
	if s.CloseWrite() == nil {
		s.SetReadDeadline(time.Now().Add(linger))
		io.Copy(io.Discard, justRead{s})
	}
	s.Close()
}

// justRead 와 justWrite 는 io.Copy 가 splice·sendfile 로 바꿔 타지 못하게 한다. vsock 에서 되는지 모르는 길이다.
type justRead struct{ io.Reader }
type justWrite struct{ io.Writer }

func copyBytes(to io.Writer, from io.Reader) (int64, error) {
	return io.CopyBuffer(justWrite{to}, justRead{from}, make([]byte, maxFrame))
}
