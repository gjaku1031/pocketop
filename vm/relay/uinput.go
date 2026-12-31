package main

import (
	"fmt"
	"log"
	"os"
	"syscall"
	"unsafe"
)

// linux/uinput.h 의 ioctl. arm64 와 amd64 에서 같다
const (
	uiDevCreate  = 0x5501
	uiDevSetup   = 0x405c5503
	uiAbsSetup   = 0x401c5504
	uiSetEvBit   = 0x40045564
	uiSetKeyBit  = 0x40045565
	uiSetRelBit  = 0x40045566
	uiSetPropBit = 0x4004556e

	busVirtual      = 6
	inputPropDirect = 1
)

type uinputSetup struct {
	bus, vendor, product, version uint16
	name                          [80]byte
	effects                       uint32
}

type uinputAbs struct {
	code                                            uint16
	_                                               uint16
	value, minimum, maximum, fuzz, flat, resolution int32
}

type inputEvent struct {
	_     [2]int64 // 시각은 커널이 채운다
	kind  uint16
	code  uint16
	value int32
}

// uinput 은 커널의 가상 장치 셋이다.
type uinput struct {
	files [deviceCount]*os.File
	batch [deviceCount][]inputEvent
}

func openUinput() (*uinput, error) {
	u := &uinput{}
	for dev, name := range []string{"Pocketop keyboard", "Pocketop pointer", "Pocketop touchscreen"} {
		f, err := createDevice(dev, name)
		if err != nil {
			return nil, fmt.Errorf("%s: %w", name, err) // 만든 것은 relay 가 끝날 때까지 두어도 해가 없다
		}
		u.files[dev] = f
	}
	return u, nil
}

func createDevice(dev int, name string) (*os.File, error) {
	f, err := os.OpenFile("/dev/uinput", os.O_RDWR, 0)
	if err != nil {
		return nil, err
	}
	set := func(request uintptr, codes ...uintptr) {
		for _, c := range codes {
			if err == nil {
				err = ioctlInt(f, request, c)
			}
		}
	}
	abs := func(maximum, resolution int32, codes ...uint16) {
		for _, c := range codes {
			if err == nil {
				err = ioctl(f, uiAbsSetup, &uinputAbs{code: c, maximum: maximum, resolution: resolution})
			}
		}
	}
	// 해상도(밀리미터에 몇)를 주어야 libinput 이 터치 화면으로 받는다
	const resolution = 200
	switch dev {
	case devKeyboard:
		set(uiSetEvBit, evKey)
		for k := uint16(1); k < keyMax; k++ {
			if isKey(k) {
				set(uiSetKeyBit, uintptr(k))
			}
		}
	case devPointer:
		set(uiSetEvBit, evKey, evRel, evAbs)
		for b := uintptr(btnLeft); b <= btnExtra; b++ {
			set(uiSetKeyBit, b)
		}
		set(uiSetRelBit, relWheel, relHWheel, relWheelHiRes, relHWheelHiRes)
		abs(absTop, resolution, absX, absY)
	case devScreen:
		set(uiSetEvBit, evKey, evAbs)
		set(uiSetKeyBit, btnTouch)
		set(uiSetPropBit, inputPropDirect)
		abs(absTop, resolution, absX, absY, absMTX, absMTY)
		abs(touchSlots-1, 0, absMTSlot)
		abs(0xffff, 0, absMTTracking)
	}
	s := uinputSetup{bus: busVirtual, vendor: 0x504f, product: uint16(dev + 1)}
	copy(s.name[:], name)
	if err == nil {
		err = ioctl(f, uiDevSetup, &s)
	}
	if err == nil {
		err = ioctlInt(f, uiDevCreate, 0)
	}
	if err != nil {
		f.Close()
		return nil, err
	}
	return f, nil
}

// batchMax 는 한 장치가 모아 두는 가장 많은 사건. 손가락 열이 한꺼번에 닿아도 70 이 안 된다.
const batchMax = 256

// emit 은 묶음의 끝까지 모아 둔다. 끝이 오지 않으면 가득 찬 것부터 넘긴다: 앱이 끝을 빠뜨려도 끝없이 쌓이지 않는다.
func (u *uinput) emit(dev int, kind, code uint16, value int32) {
	u.batch[dev] = append(u.batch[dev], inputEvent{kind: kind, code: code, value: value})
	if len(u.batch[dev]) == batchMax {
		u.send(dev)
	}
}

func (u *uinput) flush() {
	for dev := range u.batch {
		u.send(dev)
	}
}

func (u *uinput) send(dev int) {
	b := u.batch[dev]
	if len(b) == 0 {
		return
	}
	b = append(b, inputEvent{kind: evSyn})
	bytes := unsafe.Slice((*byte)(unsafe.Pointer(&b[0])), len(b)*int(unsafe.Sizeof(b[0])))
	if _, err := u.files[dev].Write(bytes); err != nil && err != syscall.EAGAIN {
		log.Printf("uinput: %v", err)
	}
	u.batch[dev] = b[:0]
}
