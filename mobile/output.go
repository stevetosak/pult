package mobile

import (
	"errors"
	"fmt"
	"sync"
)

// The callbacks that Kotlin implements all return an error: gobind then turns
// an exception thrown in Kotlin into that error. A callback without an error
// result would leave the exception pending in JNI.

// Events receives what a Machine says outside a Run. Kotlin implements it.
// Its calls come on a Go thread.
type Events interface {
	// Banner is a banner the Machine sent during a login, for example the URL
	// of a Tailscale SSH check, which the Operator opens to approve the login.
	Banner(machineID, text string) error
}

// The streams of an output Run.
const (
	Stdout = 1
	Stderr = 2
)

// Output receives an output Run. Kotlin implements it. Its calls come on a Go
// thread, one at a time; data is valid only during the call, so Kotlin copies
// what it keeps.
type Output interface {
	// Started gets the Run's id in the history before its command starts, so
	// the app can open the output of a Run of the history.
	Started(runID string) error
	Write(stream int, data []byte) error
}

// TerminalOutput receives a terminal's events. Kotlin implements it. Its calls
// come on a Go thread, one at a time; data is valid only during the call.
type TerminalOutput interface {
	// Opened: the login is done and the terminal is open; keys can be sent.
	Opened() error
	// Write is output of the terminal, for the terminal component.
	Write(data []byte) error
}

// errCallback is the write error after a Kotlin callback failed; the Core then
// ends the session.
var errCallback = errors.New("the app's output callback failed")

// outputs serialises the calls into one Output, so that stdout and stderr,
// which the Core writes from two goroutines, reach Kotlin one at a time.
type outputs struct {
	mu  sync.Mutex
	out Output
}

// started passes the Run's id to Kotlin. A failure there loses only the link
// from the history to this output; the Run goes on.
func (o *outputs) started(runID string) {
	defer recoverCallback(new(error))
	o.mu.Lock()
	defer o.mu.Unlock()
	if o.out != nil {
		_ = o.out.Started(runID)
	}
}

func (o *outputs) writer(stream int) *streamWriter {
	return &streamWriter{outputs: o, stream: stream}
}

type streamWriter struct {
	*outputs
	stream int
}

func (w *streamWriter) Write(p []byte) (n int, err error) {
	defer recoverCallback(&err)
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.out != nil {
		if err := w.out.Write(w.stream, p); err != nil {
			return 0, fmt.Errorf("%w: %v", errCallback, err)
		}
	}
	return len(p), nil
}

// terminalWriter passes a terminal's output to Kotlin.
type terminalWriter struct {
	mu  sync.Mutex
	out TerminalOutput
}

func (w *terminalWriter) Write(p []byte) (n int, err error) {
	defer recoverCallback(&err)
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.out != nil {
		if err := w.out.Write(p); err != nil {
			return 0, fmt.Errorf("%w: %v", errCallback, err)
		}
	}
	return len(p), nil
}

func (w *terminalWriter) opened() (err error) {
	defer recoverCallback(&err)
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.out != nil {
		if err := w.out.Opened(); err != nil {
			return fmt.Errorf("%w: %v", errCallback, err)
		}
	}
	return nil
}

// eventsAdapter passes the Core's events to Kotlin. A banner Kotlin fails to
// take is lost; the login goes on.
type eventsAdapter struct{ events Events }

func (e eventsAdapter) Banner(machineID, text string) {
	defer recoverCallback(new(error))
	_ = e.events.Banner(machineID, text)
}

// recoverCallback turns a panic in a callback into errCallback.
func recoverCallback(err *error) {
	if r := recover(); r != nil {
		*err = fmt.Errorf("%w: %v", errCallback, r)
	}
}
