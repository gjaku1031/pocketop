//go:build bench

package main

import (
	"flag"
	"net"
	"strconv"
)

// 폰 없는 시험대(-tags bench)만의 선택: vsock 대신 TCP 로 받는다. 누구인지 묻지 않으므로 정식 빌드에는 없다.
var (
	tcpHost = flag.String("tcp", "", "bench only: listen on this address instead of vsock")
	tcpBase = flag.Int("tcp-base", portControl, "bench only: TCP port that stands for 7000; the others follow")
)

func listenOn(port uint32) (listener, error) {
	if *tcpHost == "" {
		return listenVsock(port)
	}
	l, err := net.Listen("tcp", net.JoinHostPort(*tcpHost, strconv.Itoa(*tcpBase+int(port)-portControl)))
	return netListener{l}, err
}
