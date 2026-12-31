package main

import (
	"context"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"syscall"
)

// fail 은 앱에게 줄 실패다. 앱은 code 로 가르고, msg 는 로그에만 쓴다 (docs/avf/PROTOCOL.md "실패").
type fail struct{ code, msg string }

func (f *fail) Error() string { return f.code + ": " + f.msg }

func failf(code, format string, a ...any) error { return &fail{code, fmt.Sprintf(format, a...)} }

type failLine struct {
	ID    int64  `json:"id,omitempty"`
	OK    bool   `json:"ok"`
	Error string `json:"error"`
	Msg   string `json:"message"`
}

var errnoCodes = []struct {
	errno error
	code  string
}{
	{syscall.ENOENT, "not-found"}, {syscall.ESRCH, "not-found"}, {syscall.ENXIO, "not-found"},
	{syscall.EACCES, "denied"}, {syscall.EPERM, "denied"}, {syscall.EROFS, "denied"},
	{syscall.EEXIST, "exists"}, {syscall.ENOTEMPTY, "exists"},
	{syscall.ENOTDIR, "not-directory"}, {syscall.EISDIR, "is-directory"},
	{syscall.ENOSPC, "no-space"}, {syscall.EDQUOT, "no-space"},
	{syscall.ECONNREFUSED, "refused"}, {syscall.EBUSY, "busy"}, {syscall.ETIMEDOUT, "timeout"},
	{fs.ErrNotExist, "not-found"}, {os.ErrDeadlineExceeded, "timeout"}, {context.DeadlineExceeded, "timeout"},
}

// asFail 은 아무 실패나 앱이 가를 수 있는 꼴로 바꾼다. 모르는 것은 failed.
func asFail(err error) *fail {
	var f *fail
	if errors.As(err, &f) {
		return f
	}
	for _, e := range errnoCodes {
		if errors.Is(err, e.errno) {
			return &fail{e.code, err.Error()}
		}
	}
	return &fail{"failed", err.Error()}
}

func failure(id int64, err error) failLine {
	f := asFail(err)
	return failLine{ID: id, Error: f.code, Msg: f.msg}
}
