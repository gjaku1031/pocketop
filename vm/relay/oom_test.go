package main

import (
	"os"
	"path/filepath"
	"syscall"
	"testing"
	"time"
)

// 커널의 기록 대신 파이프에 한 줄씩 적는다
func TestOOMKillsAreTold(t *testing.T) {
	kmsg := filepath.Join(t.TempDir(), "kmsg")
	if err := syscall.Mkfifo(kmsg, 0o600); err != nil {
		t.Fatal(err)
	}
	r := &relay{events: newEvents(t.TempDir())}
	count := 0
	done := make(chan struct{})
	go func() {
		defer close(done)
		r.watchOOM(kmsg, func() int { count++; return count + 3 })
	}()
	w, err := os.OpenFile(kmsg, os.O_WRONLY, 0)
	if err != nil {
		t.Fatal(err)
	}
	for _, line := range []string{
		"6,1,10,-;random: crng init done\n",
		"6,2,20,-;tab invoked oom-killer: gfp_mask=0x140cca(GFP_HIGHUSER_MOVABLE|__GFP_COMP), order=0, oom_score_adj=200\n",
		"3,3,30,-;Out of memory: Killed process 1234 (tab (1)) total-vm:1234kB, anon-rss:99kB, file-rss:0kB, shmem-rss:0kB, UID:1000 pgtables:1kB oom_score_adj:200\n",
		"3,4,40,-;Memory cgroup out of memory: Killed process 77 (cc1plus) total-vm:1kB, anon-rss:9kB\n",
	} {
		if _, err := w.WriteString(line); err != nil {
			t.Fatal(err)
		}
		time.Sleep(20 * time.Millisecond) // 커널은 한 번 읽을 때 한 줄만 준다
	}
	w.Close()
	<-done
	all := r.events.all()
	if len(all) != 1 || string(all[0]) != `{"event":"oom","killed":5,"last":"cc1plus"}` {
		t.Fatalf("%s", all)
	}
	if err := r.events.publish([]byte(`{"event":"oom","killed":0}`), rootUID); err == nil {
		t.Fatal("a script may not take the relay's event")
	}
	if m := oomKill.FindStringSubmatch("x;Out of memory: Killed process 1234 (tab (1)) total-vm:1kB"); m == nil || m[1] != "tab (1)" {
		t.Fatal(m)
	}
}

func TestOOMCount(t *testing.T) {
	if n := parseOOMKills("nr_free_pages 1\noom_kill 12\nnuma_hit 3\n"); n != 12 {
		t.Fatal(n)
	}
	if n := parseOOMKills(""); n != 0 {
		t.Fatal(n)
	}
}
