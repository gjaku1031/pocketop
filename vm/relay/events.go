package main

import (
	"bytes"
	"encoding/json"
	"log"
	"os"
	"path/filepath"
	"slices"
	"sync"
	"syscall"
)

const (
	maxEvent = 32 << 10
	// 이름마다 마지막 사건을 쥐고 있으므로 이름의 수에 끝이 있어야 한다. 쓰는 이름은 열 안쪽이다
	maxEventNames = 64
)

// relayEvents 는 relay 스스로 내는 이름이다. 스크립트가 덮어쓰면 앱이 틀린 것을 믿는다.
var relayEvents = []string{"ports", "oom"}

// rootUID 는 relay 스스로 낸 것과 부팅, 설치, 데스크탑의 유닛이 낸 것의 임자다.
const rootUID = 0

// events 는 이름마다 마지막 사건 하나를 쥔다. 사건은 "일어난 일" 이 아니라 "지금의 상태" 다: 나중에 붙은 앱도 지금의 것을 모두
// 받고, 앱이 느려 못 받은 사이의 것은 마지막 것으로 합쳐진다. 그래서 줄이 끝없이 쌓이지 않는다.
//
// 게스트의 스크립트는 상태를 한 번만 말한다. relay 가 죽었다 다시 떠도 잊지 않게 이름마다 파일 하나로도 적어 둔다.
// 폴더가 /run 아래라 게스트를 다시 켜면 비어 있다.
type events struct {
	dir   string
	mu    sync.Mutex
	last  map[string][]byte // JSON 한 줄 (줄바꿈 없음)
	owner map[string]uint32 // 그 이름을 낸 uid
	order []string          // 처음 나온 차례
	subs  map[*subscriber]struct{}
}

// subscriber 는 사건을 받는 제어 연결 하나다.
type subscriber struct {
	pending []string      // 아직 보내지 않은 이름. 겹치지 않는다
	wake    chan struct{} // 버퍼 1
}

func newEvents(dir string) *events {
	e := &events{dir: dir, last: map[string][]byte{}, owner: map[string]uint32{}, subs: map[*subscriber]struct{}{}}
	files, _ := os.ReadDir(dir)
	for _, f := range files {
		if !callName.MatchString(f.Name()) {
			continue // 쓰다 만 것
		}
		path := filepath.Join(dir, f.Name())
		line, err := os.ReadFile(path)
		if err == nil {
			var st syscall.Stat_t
			syscall.Stat(path, &st)
			_, err = e.keep(line, st.Uid)
		}
		if err != nil {
			log.Printf("saved event %s: %v", f.Name(), err)
		}
	}
	return e
}

// publish 는 스크립트가 알린 {"event":"이름", …} 한 줄을 받아 마지막 것으로 삼고, 다시 떴을 때 읽게 적어 둔다.
func (e *events) publish(line []byte, uid uint32) error {
	name, err := eventName(line)
	if err != nil {
		return err
	}
	if slices.Contains(relayEvents, name) {
		return failf("denied", "event %s belongs to the relay", name)
	}
	if name, err = e.keep(line, uid); err != nil {
		return err
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if err := e.save(name); err != nil {
		log.Printf("save event %s: %v", name, err) // 앱에는 이미 갔다. 다시 떴을 때 모를 뿐이다
	}
	return nil
}

// save 는 이름을 바꿔 넣는다: 쓰다가 죽어도 반쪽을 읽지 않는다.
func (e *events) save(name string) error {
	if err := os.MkdirAll(e.dir, 0o700); err != nil {
		return err
	}
	half := filepath.Join(e.dir, name+".new")
	if err := os.WriteFile(half, e.last[name], 0o600); err != nil {
		return err
	}
	// 파일의 주인이 곧 그 사건의 임자다. root 가 아니면(시험) 바꿀 수 없고 이미 맞다
	if os.Geteuid() == 0 {
		if err := os.Chown(half, int(e.owner[name]), -1); err != nil {
			return err
		}
	}
	return os.Rename(half, filepath.Join(e.dir, name))
}

// withdraw 는 더는 맞지 않는 사건을 거둔다. 아직 보내지 않았으면 보내지 않는다.
func (e *events) withdraw(name string) {
	e.mu.Lock()
	defer e.mu.Unlock()
	e.drop(name)
}

// drop 은 e.mu 를 쥐고 부른다.
func (e *events) drop(name string) {
	is := func(s string) bool { return s == name }
	delete(e.last, name)
	delete(e.owner, name)
	e.order = slices.DeleteFunc(e.order, is)
	for s := range e.subs {
		s.pending = slices.DeleteFunc(s.pending, is)
	}
}

func eventName(line []byte) (string, error) {
	var h struct{ Event string }
	if err := parse(line, &h); err != nil {
		return "", err
	}
	if !callName.MatchString(h.Event) {
		return "", failf("bad-request", "event name %q", h.Event)
	}
	return h.Event, nil
}

// keep 은 한 줄을 마지막 것으로 삼는다. 같은 글이면 다시 알리지 않는다.
//
// root 가 낸 이름은 다른 사용자가 바꾸지 못한다. 이름이 다 차면 다른 사용자가 낸 가장 오래된 것을 버린다: 프로그램 하나가
// 아무 이름이나 쏟아 내도 부팅과 설치의 사건은 늘 들어간다.
func (e *events) keep(line []byte, uid uint32) (name string, err error) {
	name, err = eventName(line)
	if err != nil {
		return "", err
	}
	var one bytes.Buffer
	json.Compact(&one, line)
	e.mu.Lock()
	defer e.mu.Unlock()
	old, known := e.last[name]
	if known && uid != rootUID && e.owner[name] == rootUID {
		return "", failf("denied", "event %s belongs to root", name)
	}
	if bytes.Equal(old, one.Bytes()) {
		if uid == rootUID {
			e.owner[name] = uid
		}
		return name, nil
	}
	if !known {
		if len(e.order) == maxEventNames {
			i := slices.IndexFunc(e.order, func(s string) bool { return e.owner[s] != rootUID })
			if i < 0 {
				return "", failf("failed", "too many event names")
			}
			gone := e.order[i]
			e.drop(gone)
			os.Remove(filepath.Join(e.dir, gone))
		}
		e.order = append(e.order, name)
	}
	e.last[name] = one.Bytes()
	e.owner[name] = uid
	for s := range e.subs {
		if !slices.Contains(s.pending, name) {
			s.pending = append(s.pending, name)
		}
		s.poke()
	}
	return name, nil
}

// publishValue 는 relay 스스로 아는 상태다. 다시 뜨면 새로 재므로 적어 두지 않는다.
func (e *events) publishValue(v any) {
	if b, err := json.Marshal(v); err == nil {
		e.keep(b, rootUID)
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
