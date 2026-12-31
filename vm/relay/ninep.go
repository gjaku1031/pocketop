package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"time"
)

// phoneFiles 는 앱이 7005 에 건, 아직 붙이지 않은 연결을 쥔다. 하나면 된다: 새로 오면 앞의 것은 앱이 버린 것이다.
type phoneFiles chan stream

func (p phoneFiles) serve(c *conn) {
	for {
		select {
		case p <- c.stream: // 날연결 그대로. 바이트는 커널이 읽는다
			return
		default:
		}
		select {
		case old := <-p:
			old.Close()
		default:
		}
	}
}

// mount 요청과 7005 의 연결은 서로 다른 길로 와서 차례가 바뀔 수 있다
const phoneFilesWait = 5 * time.Second

const phoneFilesPath = "/mnt/phone"

// mountPhone 은 앱이 7005 에 건 연결을 커널의 9P 에 넘겨 폴더로 붙인다. 뒤의 9P 말은 커널과 앱이 바로 한다.
func (r *relay) mountPhone(q *request) (map[string]any, after, error) {
	h := struct{ Path, Options string }{Path: phoneFilesPath}
	if err := parse(q.line, &h); err != nil {
		return nil, nil, err
	}
	if !filepath.IsAbs(h.Path) {
		return nil, nil, failf("bad-request", "path must be absolute")
	}
	var s stream
	select {
	case s = <-r.phone:
	case <-time.After(phoneFilesWait):
		return nil, nil, failf("timeout", "no connection on port %d", portPhone)
	}
	defer s.Close() // 붙은 뒤에는 커널이 따로 쥐고 있다
	sc, ok := s.(syscall.Conn)
	if !ok {
		return nil, nil, failf("failed", "connection has no fd")
	}
	rc, err := sc.SyscallConn()
	if err != nil {
		return nil, nil, err
	}
	// 앱이 다시 떠서 거는 것이면 끊긴 옛 폴더가 남아 있다
	if m, err := mountAt(h.Path); err == nil && m.kind == "9p" {
		syscall.Unmount(h.Path, syscall.MNT_DETACH)
	}
	if err := os.MkdirAll(h.Path, 0o755); err != nil {
		return nil, nil, err
	}
	var failed error
	err = rc.Control(func(fd uintptr) {
		opts := []string{"trans=fd", fmt.Sprintf("rfdno=%d", fd), fmt.Sprintf("wfdno=%d", fd), "version=9p2000.L"}
		if h.Options != "" {
			opts = append(opts, h.Options)
		}
		failed = syscall.Mount("phone", h.Path, "9p", syscall.MS_NOSUID|syscall.MS_NODEV, strings.Join(opts, ","))
	})
	if err == nil {
		err = failed
	}
	if err != nil {
		return nil, nil, fmt.Errorf("mount 9p: %w", err)
	}
	return nil, nil, nil
}

func (r *relay) unmountPhone(q *request) (map[string]any, after, error) {
	h := struct{ Path string }{phoneFilesPath}
	if err := parse(q.line, &h); err != nil {
		return nil, nil, err
	}
	m, err := mountAt(h.Path)
	if err != nil {
		return nil, nil, err
	}
	if m.kind != "9p" {
		return nil, nil, failf("bad-request", "%s is %s, not 9p", h.Path, m.kind)
	}
	return nil, nil, syscall.Unmount(h.Path, syscall.MNT_DETACH)
}
