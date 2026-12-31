//go:build !bench

package main

// listenOn 은 앱의 연결을 받을 곳을 연다. 정식 빌드는 vsock 만 안다.
func listenOn(port uint32) (listener, error) { return listenVsock(port) }
