package main

import (
	"encoding/json"
	"log"
)

// openers 는 7003 의 머리에 온 open 의 이름마다 맡는 함수다. 새 종류는 여기에 한 줄을 더하면 되고, 있던 종류는 바뀌지 않는다.
// 맡은 함수는 답 한 줄을 쓰고(실패를 돌려주면 대신 써 준다) 연결을 끝까지 쓴 뒤 돌아온다. 닫는 것은 serveOpen 이 한다.
var openers = map[string]func(r *relay, c *conn, head []byte) error{
	"run":    openRun,
	"pty":    openPtyRun,
	"socket": openSocket,
	"tcp":    openTCP,
	"file":   openFile,
	"net":    openNet,
}

type okLine struct {
	OK bool `json:"ok"`
}

// serveOpen 은 7003 의 연결 하나를 맡는다: 머리 한 줄, 답 한 줄, 그 뒤는 종류마다.
func (r *relay) serveOpen(c *conn) {
	head, err := c.readHead()
	if err != nil {
		c.Close()
		return
	}
	var h struct{ Open string }
	if err := json.Unmarshal(head, &h); err != nil {
		c.writeLine(failure(0, failf("bad-request", "head: %v", err)))
		finish(c)
		return
	}
	fn := openers[h.Open]
	if fn == nil {
		c.writeLine(failure(0, failf("unknown", "open %q", h.Open)))
		finish(c)
		return
	}
	r.jobs.Add(1)
	err = fn(r, c, head)
	r.jobs.Add(-1)
	if err != nil {
		log.Printf("open %s: %v", h.Open, err)
		c.writeLine(failure(0, err))
	}
	finish(c)
}

// parse 는 머리나 요청의 JSON 을 푼다. 모르는 칸은 넘긴다: 새 앱이 칸을 더해도 옛 relay 가 답할 수 있게.
func parse(line []byte, into any) error {
	if err := json.Unmarshal(line, into); err != nil {
		return failf("bad-request", "%v", err)
	}
	return nil
}
