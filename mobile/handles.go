package mobile

import (
	"bytes"
	"context"
	"sync"
	"time"

	"github.com/stevetosak/pult/core/remote"
)

// Call is a call that goes over the network. It starts at once; WaitResult
// returns its result as JSON, and Cancel stops it, also during a login that
// waits for a Tailscale SSH check. Kotlin calls WaitResult on a background
// thread and Cancel when the coroutine is cancelled. (The name is not Wait:
// gobind would make it Java's wait(), which Object declares final.)
type Call struct {
	cancel context.CancelFunc
	done   chan struct{}
	result string
	err    error
}

func startCall(fn func(ctx context.Context) (any, error)) *Call {
	ctx, cancel := context.WithCancel(context.Background())
	c := &Call{cancel: cancel, done: make(chan struct{})}
	go func() {
		defer close(c.done)
		defer cancel()
		c.result, c.err = guardJSON(func() (any, error) { return fn(ctx) })
	}()
	return c
}

// Cancel stops the call. WaitResult then returns a CodeStopped error, unless the
// call ended first.
func (c *Call) Cancel() {
	if c.cancel != nil {
		c.cancel()
	}
}

// WaitResult waits until the call ends and returns its result.
func (c *Call) WaitResult() (string, error) {
	if c.done == nil {
		return "", invalidf("a Call comes from a Core method")
	}
	<-c.done
	return c.result, c.err
}

// terminalSession is what the Core returns for a terminal Run and for the
// Shell.
type terminalSession interface {
	Write(keys []byte) (int, error)
	Resize(size remote.Size) error
	Close() error
	Wait() (int, error)
}

// firstSizeWait is how long a terminal waits for the first size its component
// reports before it opens at the size it started with. The component reports
// once it is laid out, a moment after the start, and a program that reads the
// size once at its start, as pinentry does, then draws to fit.
var firstSizeWait = 500 * time.Millisecond

// Terminal is a terminal Run or the Shell. It starts at once: it waits for the
// first Resize (at most firstSizeWait), the login runs, then
// TerminalOutput.Opened says that keys can be sent. WaitResult returns
// {"exitCode":n} when the process ends; Close hangs up, also during the login.
type Terminal struct {
	cancel context.CancelFunc
	done   chan struct{}
	result string
	err    error

	sized     chan struct{} // closed by the first Resize
	sizedOnce sync.Once

	mu      sync.Mutex
	size    remote.Size
	session terminalSession // nil until opened
	closed  bool
}

type openFunc func(ctx context.Context, size remote.Size, output *terminalWriter) (terminalSession, error)

func startTerminal(rows, cols int, out TerminalOutput, open openFunc) *Terminal {
	ctx, cancel := context.WithCancel(context.Background())
	t := &Terminal{cancel: cancel, done: make(chan struct{}), sized: make(chan struct{}), size: remote.Size{Rows: rows, Cols: cols}}
	output := &terminalWriter{out: out}
	go func() {
		defer close(t.done)
		defer cancel()
		t.result, t.err = guardJSON(func() (any, error) { return t.run(ctx, output, open) })
	}()
	return t
}

func (t *Terminal) run(ctx context.Context, output *terminalWriter, open openFunc) (any, error) {
	wait := time.NewTimer(firstSizeWait)
	defer wait.Stop()
	select {
	case <-t.sized:
	case <-wait.C:
	case <-ctx.Done():
		return nil, ctx.Err()
	}
	t.mu.Lock()
	size := t.size
	t.mu.Unlock()
	session, err := open(ctx, size, output)
	if err != nil {
		return nil, err
	}
	t.mu.Lock()
	t.session = session
	closed := t.closed
	resized := t.size != size
	t.mu.Unlock()
	switch {
	case closed:
		session.Close()
	case resized:
		session.Resize(t.currentSize())
	}
	if !closed {
		if err := output.opened(); err != nil {
			session.Close()
		}
	}
	code, err := session.Wait()
	if err != nil {
		return nil, withExitCode(toBridge(err), code)
	}
	return exitJSON{ExitCode: code}, nil
}

func (t *Terminal) currentSize() remote.Size {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.size
}

// open returns the session once it is open, or an error.
func (t *Terminal) open() (terminalSession, error) {
	if t.done == nil {
		return nil, invalidf("a Terminal comes from a Core method")
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.session == nil || t.closed {
		return nil, invalidf("the terminal is not open")
	}
	return t.session, nil
}

// Write sends keys to the terminal. It is an error before Opened.
func (t *Terminal) Write(keys []byte) error {
	return guard(func() error {
		session, err := t.open()
		if err != nil {
			return err
		}
		// gobind passes the bytes by reference; the session gets its own copy.
		_, err = session.Write(bytes.Clone(keys))
		return err
	})
}

// Resize tells the terminal its new size. Before Opened, it sets the size the
// terminal opens with, and the first Resize ends the wait for it.
func (t *Terminal) Resize(rows, cols int) error {
	return guard(func() error {
		if t.done == nil {
			return invalidf("a Terminal comes from a Core method")
		}
		size := remote.Size{Rows: rows, Cols: cols}
		t.mu.Lock()
		t.size = size
		session := t.session
		t.mu.Unlock()
		t.sizedOnce.Do(func() { close(t.sized) })
		if session == nil {
			return nil
		}
		return session.Resize(size)
	})
}

// Close hangs up the terminal, or stops the login when it is not open yet.
func (t *Terminal) Close() error {
	return guard(func() error {
		if t.done == nil {
			return invalidf("a Terminal comes from a Core method")
		}
		t.mu.Lock()
		t.closed = true
		session := t.session
		t.mu.Unlock()
		t.cancel()
		if session != nil {
			return session.Close()
		}
		return nil
	})
}

// WaitResult waits until the process ends and returns {"exitCode":n}.
func (t *Terminal) WaitResult() (string, error) {
	if t.done == nil {
		return "", invalidf("a Terminal comes from a Core method")
	}
	<-t.done
	return t.result, t.err
}
