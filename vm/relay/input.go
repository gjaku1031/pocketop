package main

import (
	"encoding/binary"
	"io"
	"log"
	"sync"
)

// 앱의 입력(7002)을 가상 입력 장치로 옮긴다. 기록의 꼴은 docs/avf/PROTOCOL.md "입력".

const (
	inputRecord = 12
	inputFormat = 1
	touchSlots  = 10
	absTop      = 65535
	wheelStep   = 120
	maxWheel    = 100 * wheelStep // 한 기록에 100칸. 이보다 크면 잘못 온 값이다
)

const (
	opSyn = iota
	opKey
	opMove
	opButton
	opWheel
	opTouch
	opTouchUp
	opReset
	opPing
)

// 가상 장치 셋. 하나로 묶으면 libinput 이 무엇인지 가리지 못한다
const (
	devKeyboard = iota
	devPointer
	devScreen
	deviceCount
)

// linux/input-event-codes.h
const (
	evSyn = 0
	evKey = 1
	evRel = 2
	evAbs = 3

	relHWheel      = 6
	relWheel       = 8
	relWheelHiRes  = 11
	relHWheelHiRes = 12

	absX, absY     = 0, 1
	absMTSlot      = 0x2f
	absMTX, absMTY = 0x35, 0x36
	absMTTracking  = 0x39

	btnMisc   = 0x100
	btnLeft   = 0x110
	btnExtra  = 0x114
	btnTouch  = 0x14a
	keyOK     = 0x160
	btnDpadUp = 0x220
	keyMax    = 0x2ff
)

// sink 는 커널의 장치로 가는 길이다. 시험은 받은 것을 적는다.
type sink interface {
	emit(dev int, kind, code uint16, value int32)
	// flush 는 모은 것을 장치마다 한 묶음(SYN_REPORT)으로 보낸다
	flush()
}

// input 은 눌린 것과 닿은 손가락을 기억한다: 연결이 끊기면 모두 떼야 한다.
type input struct {
	mu       sync.Mutex
	out      sink
	current  *conn
	down     map[uint16]bool
	touching [touchSlots]bool
	nextID   int32
	restX    int32 // 한 칸(120)이 안 된 휠
	restY    int32
}

func newInput(out sink) *input { return &input{out: out, down: map[uint16]bool{}} }

// serve 는 7002 의 연결 하나를 맡는다. 한 번에 하나만: 새로 오면 앞의 것은 끊긴다.
func (in *input) serve(c *conn) {
	in.mu.Lock()
	if in.current != nil {
		in.current.Close()
	}
	in.current = c
	in.releaseAll()
	in.mu.Unlock()
	defer func() {
		in.mu.Lock()
		if in.current == c {
			in.current = nil
			in.releaseAll()
		}
		in.mu.Unlock()
		c.Close()
	}()

	hello := [inputRecord]byte{opPing, 0, inputFormat}
	if _, err := c.Write(hello[:]); err != nil {
		return
	}
	// 답을 읽지 않는 앱 때문에 입력이 서지 않도록 답은 따로 쓰고, 밀리면 버린다
	pongs := make(chan [inputRecord]byte, 64)
	defer close(pongs)
	go func() {
		for p := range pongs {
			if _, err := c.Write(p[:]); err != nil {
				c.Close()
				for range pongs {
				}
			}
		}
	}()
	told := false
	for {
		var b [inputRecord]byte
		if _, err := io.ReadFull(c, b[:]); err != nil {
			return
		}
		in.mu.Lock()
		if in.current != c {
			in.mu.Unlock()
			return
		}
		ok := in.apply(b)
		in.mu.Unlock()
		if ok && b[0] == opPing {
			select {
			case pongs <- b:
			default:
			}
		}
		if !ok && !told {
			told = true
			log.Printf("input: dropped record % x", b)
		}
	}
}

// apply 는 기록 하나를 따른다. 값이 벗어났거나 모르는 기록이면 false (연결은 끊지 않는다).
func (in *input) apply(b [inputRecord]byte) bool {
	op, slot, code := b[0], b[1], binary.LittleEndian.Uint16(b[2:])
	x, y := int32(binary.LittleEndian.Uint32(b[4:])), int32(binary.LittleEndian.Uint32(b[8:]))
	inside := x >= 0 && x <= absTop && y >= 0 && y <= absTop
	onOff := x == 0 || x == 1
	switch op {
	case opSyn:
		in.out.flush()
	case opKey:
		if !isKey(code) || !onOff {
			return false
		}
		in.press(devKeyboard, code, x == 1)
	case opMove:
		if !inside {
			return false
		}
		in.out.emit(devPointer, evAbs, absX, x)
		in.out.emit(devPointer, evAbs, absY, y)
	case opButton:
		if code < btnLeft || code > btnExtra || !onOff {
			return false
		}
		in.press(devPointer, code, x == 1)
	case opWheel:
		if max(x, -x) > maxWheel || max(y, -y) > maxWheel || min(x, y) < -maxWheel {
			return false
		}
		in.wheel(&in.restX, relHWheelHiRes, relHWheel, x)
		in.wheel(&in.restY, relWheelHiRes, relWheel, y)
	case opTouch:
		if slot >= touchSlots || !inside {
			return false
		}
		in.touch(int(slot), x, y)
	case opTouchUp:
		if slot >= touchSlots {
			return false
		}
		in.touchUp(int(slot))
	case opReset:
		in.releaseAll()
	case opPing:
	default:
		return false
	}
	return true
}

// 단추 자리(BTN_*)를 키보드에 섞으면 udev 가 마우스나 조이스틱으로 안다
func isKey(code uint16) bool {
	return code > 0 && code < btnMisc || code >= keyOK && code < btnDpadUp
}

func (in *input) press(dev int, code uint16, on bool) {
	if in.down[code] == on {
		return
	}
	value := int32(1)
	if on {
		in.down[code] = true
	} else {
		delete(in.down, code)
		value = 0
	}
	in.out.emit(dev, evKey, code, value)
}

// wheel 은 잘게 온 휠을 그대로 주고, 120 이 찰 때마다 한 칸짜리도 낸다.
func (in *input) wheel(rest *int32, hiRes, step uint16, value int32) {
	if value == 0 {
		return
	}
	in.out.emit(devPointer, evRel, hiRes, value)
	*rest += value
	if n := *rest / wheelStep; n != 0 {
		in.out.emit(devPointer, evRel, step, n)
	}
	*rest %= wheelStep
}

func (in *input) anyTouch() bool {
	for _, t := range in.touching {
		if t {
			return true
		}
	}
	return false
}

func (in *input) touch(slot int, x, y int32) {
	first := !in.anyTouch()
	in.out.emit(devScreen, evAbs, absMTSlot, int32(slot))
	if !in.touching[slot] {
		in.out.emit(devScreen, evAbs, absMTTracking, in.nextID)
		in.nextID = (in.nextID + 1) & 0xffff
		in.touching[slot] = true
	}
	in.out.emit(devScreen, evAbs, absMTX, x)
	in.out.emit(devScreen, evAbs, absMTY, y)
	if first {
		in.out.emit(devScreen, evKey, btnTouch, 1)
	}
	// 손가락 하나짜리 자리도 채운다: udev 가 장치의 종류를 이것으로 가린다
	in.out.emit(devScreen, evAbs, absX, x)
	in.out.emit(devScreen, evAbs, absY, y)
}

func (in *input) touchUp(slot int) {
	if !in.touching[slot] {
		return
	}
	in.touching[slot] = false
	in.out.emit(devScreen, evAbs, absMTSlot, int32(slot))
	in.out.emit(devScreen, evAbs, absMTTracking, -1)
	if !in.anyTouch() {
		in.out.emit(devScreen, evKey, btnTouch, 0)
	}
}

func (in *input) releaseAll() {
	for code := range in.down {
		dev := devKeyboard
		if code >= btnLeft && code <= btnExtra {
			dev = devPointer
		}
		in.press(dev, code, false)
	}
	for i := range in.touching {
		in.touchUp(i)
	}
	in.restX, in.restY = 0, 0
	in.out.flush()
}
