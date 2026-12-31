package main

import (
	"bytes"
	"encoding/json"
	"slices"
	"sync"
)

const (
	maxEvent = 32 << 10
	// 이름마다 마지막 사건을 쥐고 있으므로 이름의 수에 끝이 있어야 한다. 쓰는 이름은 열 안쪽이다
	maxEventNames = 64
)

// events 는 이름마다 마지막 사건 하나를 쥔다. 사건은 "일어난 일" 이 아니라 "지금의 상태" 다: 나중에 붙은 앱도 지금의 것을 모두
// 받고, 앱이 느려 못 받은 사이의 것은 마지막 것으로 합쳐진다. 그래서 줄이 끝없이 쌓이지 않는다.
type events struct {
	mu    sync.Mutex
	last  map[string][]byte // JSON 한 줄 (줄바꿈 없음)
	order []string          // 처음 나온 차례
	subs  map[*subscriber]struct{}
}

// subscriber 는 사건을 받는 제어 연결 하나다.
type subscriber struct {
	pending []string      // 아직 보내지 않은 이름. 겹치지 않는다
	wake    chan struct{} // 버퍼 1
}

func newEvents() *events {
	return &events{last: map[string][]byte{}, subs: map[*subscriber]struct{}{}}
}

// publish 는 {"event":"이름", …} 한 줄을 받아 마지막 것으로 삼는다. 같은 글이면 다시 알리지 않는다.
func (e *events) publish(line []byte) error {
	var h struct{ Event string }
	if err := parse(line, &h); err != nil {
		return err
	}
	if !callName.MatchString(h.Event) {
		return failf("bad-request", "event name %q", h.Event)
	}
	var one bytes.Buffer
	json.Compact(&one, line)
	e.mu.Lock()
	defer e.mu.Unlock()
	old, known := e.last[h.Event]
	if bytes.Equal(old, one.Bytes()) {
		return nil
	}
	if !known {
		if len(e.order) == maxEventNames {
			return failf("failed", "too many event names")
		}
		e.order = append(e.order, h.Event)
	}
	e.last[h.Event] = one.Bytes()
	for s := range e.subs {
		if !slices.Contains(s.pending, h.Event) {
			s.pending = append(s.pending, h.Event)
		}
		s.poke()
	}
	return nil
}

func (e *events) publishValue(v any) {
	if b, err := json.Marshal(v); err == nil {
		e.publish(b)
	}
}

func (s *subscriber) poke() {
	select {
	case s.wake <- struct{}{}:
	default:
	}
}

// subscribe 는 지금의 사건 모두를 밀린 것으로 가진 채 시작한다.
func (e *events) subscribe() *subscriber {
	e.mu.Lock()
	defer e.mu.Unlock()
	s := &subscriber{pending: slices.Clone(e.order), wake: make(chan struct{}, 1)}
	e.subs[s] = struct{}{}
	s.poke()
	return s
}

func (e *events) unsubscribe(s *subscriber) {
	e.mu.Lock()
	delete(e.subs, s)
	e.mu.Unlock()
}

// next 는 밀린 사건 하나를 꺼낸다. 없으면 nil.
func (e *events) next(s *subscriber) []byte {
	e.mu.Lock()
	defer e.mu.Unlock()
	if len(s.pending) == 0 {
		return nil
	}
	name := s.pending[0]
	s.pending = s.pending[1:]
	return e.last[name]
}

// all 은 지금의 사건 모두다 (상태 답하기).
func (e *events) all() []json.RawMessage {
	e.mu.Lock()
	defer e.mu.Unlock()
	out := []json.RawMessage{}
	for _, name := range e.order {
		out = append(out, e.last[name])
	}
	return out
}
