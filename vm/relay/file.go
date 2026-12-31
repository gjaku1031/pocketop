package main

import (
	"encoding/base64"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"unicode/utf8"
)

type fileHead struct {
	Do     string `json:"do"`
	Path   string `json:"path"`
	Path64 []byte `json:"path64"` // UTF-8 이 아닌 이름
	User   string `json:"user"`
	// get
	Offset int64  `json:"offset"`
	Length *int64 `json:"length"`
	// put
	Size    *int64 `json:"size"` // 없으면 틀로 온다
	Mode    string `json:"mode"` // 8진수
	Parents bool   `json:"parents"`
}

// entry 는 파일 하나의 모습이다.
type entry struct {
	Name     string `json:"name,omitempty"`
	Name64   string `json:"name64,omitempty"`
	Type     string `json:"type"` // file dir link fifo socket device
	Size     int64  `json:"size"`
	Mode     string `json:"mode"`
	UID      uint32 `json:"uid"`
	GID      uint32 `json:"gid"`
	Modified int64  `json:"mtime_ms"`
	// 심볼릭 링크만: 적힌 글과, 따라간 곳의 종류 (끊겼으면 없음)
	Target   string `json:"target,omitempty"`
	RealType string `json:"real_type,omitempty"`
}

// 한 줄로 답하므로 끝이 있어야 한다. 넘으면 more 로 알린다
const maxEntries = 20000

// /proc 과 /sys 의 파일은 크기를 0 이라고 한다. 이만큼까지는 읽어 보고 크기를 답한다
const maxSizeless = 4 << 20

func openFile(r *relay, c *conn, head []byte) error {
	var h fileHead
	if err := parse(head, &h); err != nil {
		return err
	}
	a, err := r.account(h.User)
	if err != nil {
		return err
	}
	path := h.Path
	if len(h.Path64) > 0 {
		path = string(h.Path64)
	}
	if rest, ok := strings.CutPrefix(path, "~/"); ok {
		path = filepath.Join(a.home, rest)
	}
	if !filepath.IsAbs(path) {
		return failf("bad-request", "path must be absolute or start with ~/")
	}
	switch h.Do {
	case "get":
		return getFile(c, a, path, &h)
	case "put":
		return putFile(c, a, path, &h)
	case "stat":
		var e entry
		if err := a.do(func() (err error) { e, err = describe(path); return }); err != nil {
			return err
		}
		return c.writeLine(struct {
			okLine
			entry
		}{okLine{true}, e})
	case "list":
		var all []entry
		var more bool
		if err := a.do(func() (err error) { all, more, err = list(path); return }); err != nil {
			return err
		}
		return c.writeLine(struct {
			okLine
			Entries []entry `json:"entries"`
			More    bool    `json:"more,omitempty"`
		}{okLine{true}, all, more})
	}
	return failf("unknown", "file %q", h.Do)
}

func getFile(c *conn, a *account, path string, h *fileHead) error {
	var f *os.File
	// O_NONBLOCK: 이름 있는 파이프를 열다 서지 않게
	err := a.do(func() (err error) { f, err = os.OpenFile(path, os.O_RDONLY|syscall.O_NONBLOCK, 0); return })
	if err != nil {
		return err
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		return err
	}
	if st.IsDir() {
		return failf("is-directory", "%s", path)
	}
	if !st.Mode().IsRegular() {
		return failf("not-regular", "%s", path)
	}
	if h.Offset < 0 || (h.Length != nil && *h.Length < 0) {
		return failf("bad-request", "negative offset or length")
	}
	var body io.Reader = f
	size := st.Size()
	if size == 0 {
		b, err := io.ReadAll(io.LimitReader(f, maxSizeless))
		if err != nil {
			return err
		}
		size = int64(len(b))
		body = strings.NewReader(string(b))
	}
	if _, err := body.(io.Seeker).Seek(h.Offset, io.SeekStart); err != nil {
		return err
	}
	size = max(0, size-h.Offset)
	if h.Length != nil {
		size = min(size, *h.Length)
	}
	err = c.writeLine(struct {
		okLine
		Size     int64  `json:"size"`
		Mode     string `json:"mode"`
		Modified int64  `json:"mtime_ms"`
	}{okLine{true}, size, octal(st.Mode()), st.ModTime().UnixMilli()})
	if err == nil {
		// 읽는 사이에 줄어든 파일이면 덜 간다. 앱은 size 와 견주어 안다
		copyBytes(c, io.LimitReader(body, size))
	}
	return nil
}

// putFile 은 옆에 새 파일을 다 쓴 뒤 이름을 바꾼다: 가운데에 끊기면 있던 파일이 그대로 남는다.
func putFile(c *conn, a *account, path string, h *fileHead) error {
	mode := os.FileMode(0o644)
	keep := h.Mode == "" // 모드를 말하지 않았으면 있던 파일의 것
	if !keep {
		m, err := strconv.ParseUint(h.Mode, 8, 12)
		if err != nil {
			return failf("bad-request", "mode %q", h.Mode)
		}
		mode = fileMode(uint32(m))
	}
	if h.Size != nil && *h.Size < 0 {
		return failf("bad-request", "negative size")
	}
	var f *os.File
	var old *syscall.Stat_t
	err := a.do(func() error {
		if h.Parents {
			if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
				return err
			}
		}
		// 심볼릭 링크면 가리키는 파일을 바꾼다 (설정 파일을 링크로 모아 두는 사람이 많다)
		if real, err := filepath.EvalSymlinks(path); err == nil {
			path = real
		}
		if st, err := os.Stat(path); err == nil {
			if st.IsDir() {
				return failf("is-directory", "%s", path)
			}
			if !st.Mode().IsRegular() {
				return failf("not-regular", "%s", path)
			}
			if keep {
				mode = st.Mode()
			}
			old, _ = st.Sys().(*syscall.Stat_t)
		}
		var err error
		f, err = os.CreateTemp(filepath.Dir(path), ".pocketop-put-*")
		return err
	})
	if err != nil {
		return err
	}
	defer f.Close()
	defer a.do(func() error { return os.Remove(f.Name()) }) // 이름을 바꾼 뒤에는 없는 이름이라 아무 일도 없다
	if err := c.writeLine(okLine{true}); err != nil {
		return nil
	}
	var n int64
	if h.Size != nil {
		n, err = copyBytes(f, io.LimitReader(c, *h.Size))
		if err == nil && n < *h.Size {
			err = io.ErrUnexpectedEOF
		}
	} else {
		n, err = copyBytes(f, newFrameBody(c))
	}
	if err == nil && old != nil && a.uid == 0 {
		err = f.Chown(int(old.Uid), int(old.Gid)) // root 로 남의 파일을 고쳐도 주인은 그대로
	}
	if err == nil {
		err = f.Chmod(mode)
	}
	if err == nil {
		err = f.Sync() // 이름만 바뀌고 내용이 디스크에 없는 채 꺼지면 빈 파일이 남는다
	}
	if err == nil {
		err = a.do(func() error { return os.Rename(f.Name(), path) })
	}
	if err != nil {
		return err
	}
	return c.writeLine(struct {
		okLine
		Size int64 `json:"size"`
	}{okLine{true}, n})
}

func describe(path string) (entry, error) {
	st, err := os.Lstat(path)
	if err != nil {
		return entry{}, err
	}
	return newEntry(path, st), nil
}

func list(path string) ([]entry, bool, error) {
	d, err := os.Open(path)
	if err != nil {
		return nil, false, err
	}
	defer d.Close()
	names, err := d.ReadDir(maxEntries + 1)
	if err != nil && err != io.EOF {
		return nil, false, err
	}
	more := len(names) > maxEntries
	all := []entry{}
	for _, n := range names[:min(len(names), maxEntries)] {
		st, err := n.Info()
		if err != nil {
			continue // 읽는 사이에 지워졌다
		}
		e := newEntry(filepath.Join(path, n.Name()), st)
		if utf8.ValidString(n.Name()) {
			e.Name = n.Name()
		} else {
			e.Name64 = base64.StdEncoding.EncodeToString([]byte(n.Name()))
		}
		all = append(all, e)
	}
	return all, more, nil
}

func newEntry(path string, st os.FileInfo) entry {
	e := entry{Type: typeOf(st.Mode()), Size: st.Size(), Mode: octal(st.Mode()), Modified: st.ModTime().UnixMilli()}
	if s, ok := st.Sys().(*syscall.Stat_t); ok {
		e.UID, e.GID = s.Uid, s.Gid
	}
	if e.Type == "link" {
		e.Target, _ = os.Readlink(path)
		if real, err := os.Stat(path); err == nil {
			e.RealType = typeOf(real.Mode())
		}
	}
	return e
}

func typeOf(m os.FileMode) string {
	switch {
	case m.IsRegular():
		return "file"
	case m.IsDir():
		return "dir"
	case m&os.ModeSymlink != 0:
		return "link"
	case m&os.ModeNamedPipe != 0:
		return "fifo"
	case m&os.ModeSocket != 0:
		return "socket"
	}
	return "device"
}

// Go 의 FileMode 는 setuid 같은 비트의 자리가 리눅스와 다르다
var specialBits = []struct {
	bit  uint32
	mode os.FileMode
}{{0o4000, os.ModeSetuid}, {0o2000, os.ModeSetgid}, {0o1000, os.ModeSticky}}

func octal(m os.FileMode) string {
	n := uint32(m.Perm())
	for _, s := range specialBits {
		if m&s.mode != 0 {
			n |= s.bit
		}
	}
	return "0" + strconv.FormatUint(uint64(n), 8)
}

func fileMode(n uint32) os.FileMode {
	m := os.FileMode(n & 0o777)
	for _, s := range specialBits {
		if n&s.bit != 0 {
			m |= s.mode
		}
	}
	return m
}
