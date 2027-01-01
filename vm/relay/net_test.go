package main

import (
	"errors"
	"strings"
	"testing"
)

// 물음 하나: 머리, 이름 a.example, 형 A, 그리고 EDNS 의 OPT (UDP 로 1232 까지 받는다)
const dnsQuestion = "\x12\x34\x01\x20\x00\x01\x00\x00\x00\x00\x00\x01" + "\x01a\x07example\x00" + "\x00\x01\x00\x01"
const dnsOPT = "\x00\x00\x29\x04\xd0\x00\x00\x00\x00\x00\x00"

func TestNameAnswers(t *testing.T) {
	q := []byte(dnsQuestion + dnsOPT)
	if n := udpSize(q); n != 1232 {
		t.Errorf("with EDNS %d", n)
	}
	if n := udpSize([]byte(dnsQuestion)); n != 512 {
		t.Errorf("without EDNS %d", n)
	}
	body := "\x00\x01\x00\x00\x00\x00\x00\x00" + dnsQuestion[12:]
	if got := string(refuse(q)); got != "\x12\x34\x81\x82"+body {
		t.Errorf("SERVFAIL %x", got)
	}
	if got := string(truncate(q)); got != "\x12\x34\x83\x80"+body {
		t.Errorf("truncated %x", got)
	}
	for _, bad := range []string{"", "x", dnsQuestion[:12], dnsQuestion[:20], dnsQuestion[:len(dnsQuestion)-1], dnsQuestion[:12] + "\xc0\x0c\x00\x01\x00\x01", dnsQuestion[:12] + "\x3f"} {
		if refuse([]byte(bad)) != nil || truncate([]byte(bad)) != nil || udpSize([]byte(bad)) != 512 {
			t.Errorf("answered %x", bad)
		}
	}
}

func TestOutgoingRules(t *testing.T) {
	b := newBench(t)
	if _, r := b.open(object{"open": "net", "via": "around"}); r["error"] != "bad-request" {
		t.Errorf("%v", r)
	}
	rules, err := netMode{Via: "none", V4: true, V6: true}.rules()
	if err != nil || strings.Contains(rules, "redirect") {
		t.Errorf("none 은 아무것도 돌리지 않는다: %v", err)
	}
	// pocketop-install 의 no_way 가 이 글로 막힌 까닭을 가린다
	if held := heldMark(rules); strings.Count(held, "\tcomment \"held\"\n") != 1 || strings.Contains(rules, `"held"`) {
		t.Error("앱이 말하기 전에 막은 것만 표시한다")
	}
	// 규칙을 바꾸지 못하면 앱이 안다. 규칙이 정말 막고 돌리는지는 vm/session/net/test 가 본다
	o := &outward{nft: func(string) error { return errors.New("nft: no") }}
	if o.set(netMode{Via: "none"}) == nil {
		t.Error("앱은 막힌 줄 안다")
	}
}
