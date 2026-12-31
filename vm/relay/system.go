package main

import (
	"context"
	"encoding/hex"
	"fmt"
	"log"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"slices"
	"strconv"
	"strings"
	"syscall"
	"time"
)

func trim(b []byte) string { return strings.TrimSpace(string(b)) }

// disks 는 사람이 보는 두 디스크의 자리다 (docs/avf/DESIGN.md "디스크"). 따로 붙지 않은 자리는 답에서 뺀다.
var disks = []string{"/", "/home"}

func (r *relay) status(*request) (map[string]any, after, error) {
	mem := meminfo()
	out := map[string]any{
		"up_ms":            uptimeMs(),
		"time_ms":          time.Now().UnixMilli(),
		"cpus":             runtime.NumCPU(),
		"load":             load(),
		"mem_total_kb":     mem["MemTotal"],
		"mem_available_kb": mem["MemAvailable"],
		"swap_total_kb":    mem["SwapTotal"],
		"swap_free_kb":     mem["SwapFree"],
		"disks":            diskSpace(),
		"jobs":             r.jobs.Load(),
		"calls":            r.calls.spare(),
		"events":           r.events.all(),
	}
	return out, nil, nil
}

func uptimeMs() int64 {
	b, _ := os.ReadFile("/proc/uptime")
	first, _, _ := strings.Cut(string(b), " ")
	s, _ := strconv.ParseFloat(first, 64)
	return int64(s * 1000)
}

func load() float64 {
	b, _ := os.ReadFile("/proc/loadavg")
	first, _, _ := strings.Cut(string(b), " ")
	n, _ := strconv.ParseFloat(first, 64)
	return n
}

func meminfo() map[string]int64 {
	b, _ := os.ReadFile("/proc/meminfo")
	m := map[string]int64{}
	for line := range strings.Lines(string(b)) {
		if f := strings.Fields(line); len(f) >= 2 {
			m[strings.TrimSuffix(f[0], ":")], _ = strconv.ParseInt(f[1], 10, 64)
		}
	}
	return m
}

func diskSpace() []map[string]any {
	out := []map[string]any{}
	var seen []uint64
	for _, path := range disks {
		var st syscall.Stat_t
		var fs syscall.Statfs_t
		if syscall.Stat(path, &st) != nil || slices.Contains(seen, uint64(st.Dev)) || syscall.Statfs(path, &fs) != nil {
			continue
		}
		seen = append(seen, uint64(st.Dev))
		out = append(out, map[string]any{"path": path, "size": int64(fs.Blocks) * fs.Bsize, "free": int64(fs.Bavail) * fs.Bsize})
	}
	return out
}

// 이보다 작게 어긋난 시계는 두고 본다. 요청이 오는 데 걸린 시간도 이쯤이라 맞춰도 더 맞지 않고, 시계만 앞뒤로 뛴다
const clockSlack = 50 * time.Millisecond

// setClock 은 게스트의 시계를 폰의 것에 맞춘다. 폰이 자는 동안 게스트의 시계는 멈춰 있다.
func (r *relay) setClock(q *request) (map[string]any, after, error) {
	var h struct {
		Ms int64 `json:"ms"`
	}
	if err := parse(q.line, &h); err != nil {
		return nil, nil, err
	}
	if h.Ms <= 0 {
		return nil, nil, failf("bad-request", "ms is missing")
	}
	want := time.UnixMilli(h.Ms)
	off := time.Since(want) // + 면 게스트가 빨랐다
	set := off.Abs() >= clockSlack
	if set {
		tv := syscall.NsecToTimeval(want.UnixNano())
		if err := syscall.Settimeofday(&tv); err != nil {
			return nil, nil, err
		}
	}
	return map[string]any{"offset_ms": off.Milliseconds(), "set": set}, nil, nil
}

func (r *relay) syncDisks(*request) (map[string]any, after, error) {
	syscall.Sync()
	return nil, nil, nil
}

// powerOff 는 답한 뒤에 끈다. force 면 서비스들을 기다리지 않고 디스크만 맞추고 끈다.
func (r *relay) powerOff(q *request) (map[string]any, after, error) {
	var h struct{ Force bool }
	if err := parse(q.line, &h); err != nil {
		return nil, nil, err
	}
	return nil, func() { r.shutdown(h.Force) }, nil
}

func shutdown(force bool) {
	log.Printf("poweroff force=%v", force)
	if _, err := os.Stat("/run/systemd/system"); err == nil && !force {
		// 앱이 정한 끄기다. 데스크탑이 건 "끄지 말기" 가 막지 못하게
		out, err := exec.Command("systemctl", "--no-wall", "--check-inhibitors=no", "poweroff").CombinedOutput()
		if err == nil {
			return
		}
		log.Printf("systemctl poweroff: %v %s", err, out)
	}
	syscall.Sync()
	syscall.Reboot(syscall.LINUX_REBOOT_CMD_POWER_OFF)
}

// growDisk 는 앱이 디스크 파일을 늘린 뒤 파일 시스템을 거기까지 늘린다. 늘어난 크기는 다음에 켤 때 보인다.
func (r *relay) growDisk(q *request) (map[string]any, after, error) {
	h := struct{ Path string }{"/home"}
	if err := parse(q.line, &h); err != nil {
		return nil, nil, err
	}
	m, err := mountAt(h.Path)
	if err != nil {
		return nil, nil, err
	}
	if m.kind != "ext4" {
		return nil, nil, failf("bad-request", "%s is %s, not ext4", h.Path, m.kind)
	}
	if out, err := exec.Command("resize2fs", m.source).CombinedOutput(); err != nil {
		return nil, nil, failf("failed", "resize2fs: %v %s", err, out)
	}
	var fs syscall.Statfs_t
	if err := syscall.Statfs(h.Path, &fs); err != nil {
		return nil, nil, err
	}
	return map[string]any{"size": int64(fs.Blocks) * fs.Bsize}, nil, nil
}

type mounted struct{ kind, source string }

// mountAt 은 path 에 붙어 있는 것을 찾는다. 겹쳐 붙었으면 맨 위의 것.
func mountAt(path string) (mounted, error) {
	b, err := os.ReadFile("/proc/self/mountinfo")
	if err != nil {
		return mounted{}, err
	}
	var m mounted
	for line := range strings.Lines(string(b)) {
		// 36 35 98:0 /root /mount/point rw - ext4 /dev/root rw
		left, right, _ := strings.Cut(line, " - ")
		l, r := strings.Fields(left), strings.Fields(right)
		if len(l) >= 5 && len(r) >= 2 && l[4] == path {
			m = mounted{r[0], r[1]}
		}
	}
	if m.kind == "" {
		return m, failf("not-found", "nothing is mounted at %s", path)
	}
	return m, nil
}

// port 는 게스트에서 듣고 있는 TCP 포트 하나다.
type port struct {
	Port int    `json:"port"`
	Addr string `json:"addr"`
	UID  int    `json:"uid"`
}

// 새로 열린 포트를 알아채는 박자. 커널은 "듣기 시작함" 을 알려 주지 않아 훑어야 한다
const portsEvery = 2 * time.Second

// listPorts 는 듣는 포트를 답한다. watch 면 그 뒤로 바뀔 때마다 사건 ports 도 낸다. 훑는 일은 폰을 깨우므로 앱이 바랄 때만,
// 켠 앱의 제어 연결이 이어진 동안만 한다.
func (r *relay) listPorts(q *request) (map[string]any, after, error) {
	var h struct{ Watch *bool }
	if err := parse(q.line, &h); err != nil {
		return nil, nil, err
	}
	if h.Watch != nil {
		r.mu.Lock()
		if r.control == q.from { // 그새 끊긴 앱의 것이면 켜지 않는다
			r.stopPorts()
			if *h.Watch {
				ctx, stop := context.WithCancel(context.Background())
				r.portsStop = stop
				go r.watchPorts(ctx)
			}
		}
		r.mu.Unlock()
	}
	return map[string]any{"ports": listening()}, nil, nil
}

// stopPorts 는 지켜보기를 멈추고, 더는 "지금의 상태" 가 아닌 사건을 거둔다. r.mu 를 쥐고 부른다.
func (r *relay) stopPorts() {
	if r.portsStop != nil {
		r.portsStop()
		r.portsStop = nil
		r.events.withdraw("ports")
	}
}

func (r *relay) watchPorts(ctx context.Context) {
	t := time.NewTicker(portsEvery)
	defer t.Stop()
	for {
		now := map[string]any{"event": "ports", "ports": listening()}
		r.mu.Lock()
		if ctx.Err() == nil { // 멈춘 뒤에 내면 거둔 것이 되살아난다
			r.events.publishValue(now) // 같은 목록이면 알리지 않는다
		}
		r.mu.Unlock()
		select {
		case <-ctx.Done():
			return
		case <-t.C:
		}
	}
}

func listening() []port {
	all := []port{}
	for _, file := range []string{"/proc/net/tcp", "/proc/net/tcp6"} {
		b, _ := os.ReadFile(file)
		all = append(all, parsePorts(string(b))...)
	}
	slices.SortFunc(all, func(a, b port) int {
		if a.Port != b.Port {
			return a.Port - b.Port
		}
		return strings.Compare(a.Addr, b.Addr)
	})
	return all
}

func parsePorts(table string) []port {
	var out []port
	for line := range strings.Lines(table) {
		f := strings.Fields(line)
		if len(f) < 8 || f[3] != "0A" { // TCP_LISTEN
			continue
		}
		host, num, _ := strings.Cut(f[1], ":")
		n, err := strconv.ParseUint(num, 16, 16)
		ip, err2 := hex.DecodeString(host)
		if err != nil || err2 != nil {
			continue
		}
		// 커널은 주소를 4바이트씩 이 기계의 순서(리틀 엔디언)로 적는다
		for i := 0; i+4 <= len(ip); i += 4 {
			slices.Reverse(ip[i : i+4])
		}
		uid, _ := strconv.Atoi(f[7])
		out = append(out, port{int(n), net.IP(ip).String(), uid})
	}
	return out
}

// 메모리가 모자랄 때 relay 가 먼저 죽으면 터미널과 데스크탑이 앱에서 한꺼번에 끊긴다. 그래서 relay 는 뒤로 미루고,
// 띄운 프로그램은 보통으로 되돌린다
const oomScore = -900

func protectFromOOM() { writeOOM("self", oomScore) }

func resetOOM(pid int) {
	if os.Geteuid() == 0 {
		writeOOM(strconv.Itoa(pid), 0)
	}
}

func writeOOM(who string, score int) {
	os.WriteFile(filepath.Join("/proc", who, "oom_score_adj"), []byte(fmt.Sprint(score)), 0)
}
