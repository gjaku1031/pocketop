package main

import (
	"encoding/json"
	"log"
	"os"
	"sync"
	"time"
)

// 규약의 판. 있던 것의 뜻이 바뀔 때만 올린다. 더하기만 했으면 그대로다 (docs/avf/PROTOCOL.md "판")
const protocol = 1

// 앱이 답을 기다리지 않고 겹쳐 보낼 수 있는 요청의 수. 넘으면 앞의 것이 끝날 때까지 읽지 않는다
const maxRequests = 32

// request 는 7000 의 요청 하나다.
type request struct {
	ID   int64  `json:"id"`
	Do   string `json:"do"`
	line []byte
	from *conn
}

// after 는 답이 나간 뒤에 할 일이다 (끄기).
type after func()

// controls 는 요청의 이름마다 맡는 함수다. 새 요청은 여기에 한 줄을 더한다. 돌려준 값의 칸들이 답에 그대로 들어간다.
// 요청마다 고루틴이 따로라 오래 걸리는 것이 다른 것을 막지 않는다.
var controls = map[string]func(r *relay, q *request) (map[string]any, after, error){
	"status":   (*relay).status,
	"time":     (*relay).setClock,
	"sync":     (*relay).syncDisks,
	"poweroff": (*relay).powerOff,
	"mount":    (*relay).mountPhone,
	"unmount":  (*relay).unmountPhone,
	"grow":     (*relay).growDisk,
	"ports":    (*relay).listPorts,
}

type helloLine struct {
	Hello struct {
		Proto  int    `json:"proto"`
		Relay  string `json:"relay"`
		Kernel string `json:"kernel"`
		Boot   string `json:"boot"`
		Ubuntu bool   `json:"ubuntu"`
	} `json:"hello"`
}

// serveControl 은 7000 의 연결 하나를 맡는다. 새 연결이 오면 앞의 것은 끊는다: 앱이 다시 떠서 거는 것이다.
func (r *relay) serveControl(c *conn) {
	defer c.Close()
	var hello helloLine
	hello.Hello.Proto, hello.Hello.Relay, hello.Hello.Kernel, hello.Hello.Boot = protocol, version, kernelRelease(), bootID()
	hello.Hello.Ubuntu = inUbuntu()
	if c.writeLine(hello) != nil {
		return
	}
	line, err := c.readHead()
	if err != nil {
		return
	}
	var peer struct {
		Hello struct {
			Proto int
			App   string
		}
	}
	json.Unmarshal(line, &peer)
	same := peer.Hello.Proto == protocol
	if !same {
		log.Printf("control: app speaks protocol %d, relay %d: only poweroff", peer.Hello.Proto, protocol)
	}

	r.mu.Lock()
	if r.control != nil {
		r.control.Close()
	}
	r.control = c
	r.stopPorts() // 앞의 앱이 켜 둔 것
	r.mu.Unlock()
	defer func() {
		r.mu.Lock()
		if r.control == c {
			r.control = nil
			r.stopPorts()
		}
		r.mu.Unlock()
	}()

	var write sync.Mutex // 줄이 섞이지 않게
	send := func(b []byte) error {
		write.Lock()
		defer write.Unlock()
		_, err := c.Write(append(b[:len(b):len(b)], '\n'))
		return err
	}
	done := make(chan struct{})
	defer close(done)
	if same {
		go r.tell(send, done)
	}

	slots := make(chan struct{}, maxRequests)
	for {
		line, err := c.readLine(maxHead)
		if err != nil {
			return
		}
		q := &request{line: line, from: c}
		if err := json.Unmarshal(line, q); err != nil {
			b, _ := json.Marshal(failure(0, failf("bad-request", "%v", err)))
			send(b)
			continue
		}
		slots <- struct{}{}
		go func() {
			defer func() { <-slots }()
			r.answer(q, same, send)
		}()
	}
}

// tell 은 사건을 앱에 보낸다. 앱이 느리면 여기서 막히고, 그동안의 사건은 마지막 것으로 합쳐진다.
func (r *relay) tell(send func([]byte) error, done chan struct{}) {
	s := r.events.subscribe()
	defer r.events.unsubscribe(s)
	for {
		select {
		case <-done:
			return
		case <-s.wake:
		}
		for b := r.events.next(s); b != nil; b = r.events.next(s) {
			if send(b) != nil {
				return
			}
		}
	}
}

func (r *relay) answer(q *request, same bool, send func([]byte) error) {
	fn := controls[q.Do]
	var out map[string]any
	var then after
	var err error
	switch {
	case fn == nil:
		err = failf("unknown", "do %q", q.Do)
	case !same && q.Do != "poweroff":
		err = failf("protocol", "relay speaks protocol %d", protocol)
	default:
		out, then, err = fn(r, q)
	}
	var b []byte
	if err != nil {
		log.Printf("control %s: %v", q.Do, err)
		b, _ = json.Marshal(failure(q.ID, err))
	} else {
		if out == nil {
			out = map[string]any{}
		}
		out["id"], out["ok"] = q.ID, true
		b, _ = json.Marshal(out)
	}
	if then == nil {
		send(b)
		return
	}
	// 답을 받지 않는 앱 때문에 끄기가 멈추지 않게
	sent := make(chan struct{})
	go func() { send(b); close(sent) }()
	select {
	case <-sent:
	case <-time.After(time.Second):
	}
	then()
}

func (r *relay) account(name string) (*account, error) {
	if name == "" {
		name = r.defaultUser
	}
	return lookAccount(name)
}

func bootID() string {
	b, _ := os.ReadFile("/proc/sys/kernel/random/boot_id")
	return trim(b)
}

func kernelRelease() string {
	b, _ := os.ReadFile("/proc/sys/kernel/osrelease")
	return trim(b)
}
