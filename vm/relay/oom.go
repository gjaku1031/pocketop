package main

import (
	"errors"
	"log"
	"os"
	"regexp"
	"strconv"
	"strings"
	"syscall"
)

// 커널이 메모리가 모자라 프로그램을 끝낼 때마다 남기는 줄. 이름에 괄호가 들 수 있고, 찍지 못할 글자는 커널이 바꿔 적는다
var oomKill = regexp.MustCompile(`Killed process \d+ \((.*)\) total-vm:`)

// watchOOM 은 커널의 기록을 읽어, 메모리가 모자라 끝낸 프로그램의 수와 마지막 이름을 사건 oom 으로 낸다. 줄이 없는 동안은 잔다.
// 열면 쥐고 있는 기록의 처음부터 오므로 relay 가 다시 떠도 마지막 것을 안다.
func (r *relay) watchOOM(kmsg string, killed func() int) {
	f, err := os.Open(kmsg)
	if err != nil {
		log.Printf("out-of-memory kills will not be told: %v", err)
		return
	}
	defer f.Close()
	b := make([]byte, 8<<10) // 한 번에 한 줄이 온다. 커널의 한 줄은 이보다 짧다
	for {
		n, err := f.Read(b)
		if errors.Is(err, syscall.EPIPE) {
			continue // 읽기 전에 덮어쓴 줄. 다음 읽기가 남은 것부터 준다
		}
		if err != nil {
			log.Printf("kernel log: %v", err)
			return
		}
		if m := oomKill.FindSubmatch(b[:n]); m != nil {
			r.events.publishValue(map[string]any{"event": "oom", "killed": killed(), "last": string(m[1])})
		}
	}
}

// oomKills 는 켜진 뒤 끝낸 프로그램의 수다. 커널의 기록은 오래되면 덮어쓰므로 줄을 세지 않는다.
func oomKills() int {
	b, _ := os.ReadFile("/proc/vmstat")
	return parseOOMKills(string(b))
}

func parseOOMKills(vmstat string) int {
	for line := range strings.Lines(vmstat) {
		if v, ok := strings.CutPrefix(line, "oom_kill "); ok {
			n, _ := strconv.Atoi(strings.TrimSpace(v))
			return n
		}
	}
	return 0
}
