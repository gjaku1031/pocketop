package main

import (
	"encoding/binary"
	"fmt"
	"io"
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

// inUbuntu 는 뿌리가 디스크의 우분투인지 답한다. 아직 initrd 면 폰의 파일을 붙이지 않는다: 쓰는 프로그램이 없고, initrd 는 뿌리의 파일을
// 모두 지우며 우분투로 넘어간다(switch_root). 우리가 아는 우분투의 뿌리만 맞다고 한다. 모르거나 읽지 못하면 아니다.
func inUbuntu() bool {
	m, err := mountAt("/")
	return err == nil && ubuntuRoot(m)
}

func ubuntuRoot(m mounted) bool { return m.kind == "ext4" && strings.HasPrefix(m.source, "/dev/") }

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
	// 앱도 우분투라고 답한 relay 에만 붙이지만 여기서 한 번 더 막는다. 폰의 사진이 걸려 있다
	if !inUbuntu() {
		return nil, nil, failf("failed", "Ubuntu has not started yet")
	}
	// 앱이 기다리다 다시 부르면 앞의 것이 아직 붙이는 중일 수 있다. 연결을 집기 전에 잠가야 나중에 온 연결이 나중에 붙는다
	r.folder.Lock()
	defer r.folder.Unlock()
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
	// 앱이 다시 떠서 거는 것이면 끊긴 옛 폴더가 남아 있다. closePhone 이 붙인 것은 밑에 남긴다
	if err := letGo(h.Path); err != nil {
		return nil, nil, err
	}
	// 막아 둔 것이 붙어 있으면 폴더는 있다. 그 자리는 무엇을 물어도 오류라 있는지 볼 수 없다
	if m, err := mountAt(h.Path); err != nil || m != noPhoneMount {
		if err := os.MkdirAll(h.Path, 0o755); err != nil {
			return nil, nil, err
		}
	}
	var failed error
	err = rc.Control(func(fd uintptr) { failed = mount9p(phoneMount.source, h.Path, fd, h.Options) })
	if err == nil {
		err = failed
	}
	return nil, nil, err
}

// 붙어 있는 것을 source 로 가른다: 폰의 폴더와, 폰이 붙기 전에 막아 두는 것
var phoneMount, noPhoneMount = mounted{"9p", "phone"}, mounted{"9p", "no-phone"}

// letGo 는 path 의 맨 위에 폰의 폴더가 있는 동안 뗀다.
func letGo(path string) error {
	for {
		if m, err := mountAt(path); err != nil || m != phoneMount {
			return nil
		}
		if err := syscall.Unmount(path, syscall.MNT_DETACH); err != nil {
			return err
		}
	}
}

func mount9p(source, path string, fd uintptr, options string) error {
	opts := fmt.Sprintf("trans=fd,rfdno=%d,wfdno=%d,version=9p2000.L", fd, fd)
	if options != "" {
		opts += "," + options
	}
	if err := syscall.Mount(source, path, "9p", syscall.MS_NOSUID|syscall.MS_NODEV, opts); err != nil {
		return fmt.Errorf("mount 9p: %w", err)
	}
	return nil
}

// closePhone 은 폰이 붙기 전의 폴더를 막는다. 빈 폴더로 두면 rsync --delete 가 폰의 파일이 모두 지워진 줄 알고 백업을 비운다.
// 권한으로는 root 를 막지 못하므로, 붙일 때 묻는 것에만 답하고 끊은 9P 를 붙여 둔다: 그 뒤로는 누가 무엇을 해도 입출력 오류다.
// 폰의 폴더는 이 위에 붙는다.
func closePhone(path string) error {
	if m, err := mountAt(path); err == nil && m.kind == "9p" {
		return nil // relay 만 다시 떴다
	}
	if err := os.MkdirAll(path, 0o755); err != nil {
		return err
	}
	// 사람이 링크로 바꿔 두었으면 막지 않는다. 가리키는 폴더는 우리 것이 아니라 권한도 바꾸지 않는다
	if i, err := os.Lstat(path); err != nil {
		return err
	} else if !i.IsDir() {
		return fmt.Errorf("%s is a link", path)
	}
	// 다음에 켤 때 이 데몬이 뜨기 전까지는 이것이 보통 사용자를 막는다
	if err := os.Chmod(path, 0); err != nil {
		return err
	}
	ours, kernels, err := socketPair()
	if err != nil {
		return err
	}
	defer kernels.Close()
	go answerMount(ours)
	defer ours.Close() // 붙기 전에 끊으면 커널이 답을 읽지 않고 그만둔다
	return mount9p(noPhoneMount.source, path, kernels.Fd(), "msize=4096")
}

func socketPair() (*os.File, *os.File, error) {
	p, err := syscall.Socketpair(syscall.AF_UNIX, syscall.SOCK_STREAM|syscall.SOCK_CLOEXEC, 0)
	if err != nil {
		return nil, nil, err
	}
	return os.NewFile(uintptr(p[0]), "9p"), os.NewFile(uintptr(p[1]), "9p"), nil
}

// answerMount 는 9P 를 붙이는 커널의 세 물음(version, attach, getattr)에 '아무도 못 여는 빈 폴더' 라고 답한다. 다른 것을 물으면 끊는다.
// 끊지 않으면 붙이는 가운데 뜻밖의 것을 물은 커널이 답을 끝없이 기다리고, relay 는 포트를 열지 못한다.
func answerMount(c io.ReadWriteCloser) {
	defer c.Close()
	le := binary.LittleEndian
	qid := append([]byte{0x80}, make([]byte, 12)...)
	for {
		var head [7]byte
		if _, err := io.ReadFull(c, head[:]); err != nil {
			return
		}
		body := make([]byte, max(int(le.Uint32(head[:]))-len(head), 0)&0xffff)
		if _, err := io.ReadFull(c, body); err != nil {
			return
		}
		var a []byte
		switch head[4] {
		case 100: // Tversion: 크기와 판을 그대로 돌려준다
			a = body
		case 104: // Tattach
			a = qid
		case 24: // Tgetattr: 물은 것, qid, 폴더인데 권한이 없음, 나머지는 0
			a = append(le.AppendUint64(nil, 0x7ff), qid...)
			a = append(le.AppendUint32(a, syscall.S_IFDIR), make([]byte, 153-25)...)
		default:
			return
		}
		m := append(le.AppendUint32(nil, uint32(len(head)+len(a))), head[4]+1, head[5], head[6])
		if _, err := c.Write(append(m, a...)); err != nil {
			return
		}
	}
}

func (r *relay) unmountPhone(q *request) (map[string]any, after, error) {
	h := struct{ Path string }{phoneFilesPath}
	if err := parse(q.line, &h); err != nil {
		return nil, nil, err
	}
	r.folder.Lock()
	defer r.folder.Unlock()
	m, err := mountAt(h.Path)
	if err != nil {
		return nil, nil, err
	}
	if m != phoneMount {
		return nil, nil, failf("bad-request", "%s is %s, not the phone's files", h.Path, m.source)
	}
	return nil, nil, letGo(h.Path)
}
