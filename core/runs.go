package core

import (
	"context"
	"errors"
	"fmt"
	"io"
	"strings"
	"time"

	"github.com/stevetosak/pult/action"
	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/core/store"
)

var (
	// ErrNotConfirmed refuses a Run of an Action whose pin the Operator has
	// not confirmed as it is now.
	ErrNotConfirmed = errors.New("the Action is not confirmed as it is now")
	// ErrWrongKind refuses a Run through the call of the other Kind.
	ErrWrongKind = errors.New("the Action is of another Kind")
)

// The Fault of a Run that has no exit code.
const (
	FaultStopped        = "stopped by the Operator"
	FaultConnectionLost = "connection lost"
)

// Run runs an Action of the Kind output and streams its output. The Machine's
// pult checks the pin and the values again before the command starts. The
// history keeps the Run; it is never started again by itself.
func (c *Core) Run(ctx context.Context, id string, a action.Action, values map[string]string, stdout, stderr io.Writer) (int, error) {
	conn, command, err := c.prepareRun(ctx, id, a, values, action.KindOutput)
	if err != nil {
		return remote.NoExit, err
	}
	start := time.Now()
	code, err := conn.Command(ctx, command, stdout, stderr)
	c.record(id, a, values, start, code, err)
	return code, err
}

// TerminalRun is a Run of an Action of the Kind terminal. The history keeps
// it when its process ends, never what was typed into it.
type TerminalRun struct {
	terminal *remote.Terminal
	ended    chan struct{}
	code     int
	err      error
}

// StartTerminalRun starts an Action of the Kind terminal in a terminal of the
// given size; ctx bounds only the login.
func (c *Core) StartTerminalRun(ctx context.Context, id string, a action.Action, values map[string]string, size remote.Size, output io.Writer) (*TerminalRun, error) {
	conn, command, err := c.prepareRun(ctx, id, a, values, action.KindTerminal)
	if err != nil {
		return nil, err
	}
	start := time.Now()
	terminal, err := conn.Terminal(command, size, output)
	if err != nil {
		c.record(id, a, values, start, remote.NoExit, err)
		return nil, err
	}
	run := &TerminalRun{terminal: terminal, ended: make(chan struct{})}
	go func() {
		defer close(run.ended)
		run.code, run.err = terminal.Wait()
		c.record(id, a, values, start, run.code, run.err)
	}()
	return run, nil
}

// Write sends keys to the terminal.
func (r *TerminalRun) Write(keys []byte) (int, error) { return r.terminal.Write(keys) }

// Resize tells the terminal its new size.
func (r *TerminalRun) Resize(size remote.Size) error { return r.terminal.Resize(size) }

// Close hangs up the terminal.
func (r *TerminalRun) Close() error { return r.terminal.Close() }

// Wait waits until the process ends and the history keeps the Run, and
// returns its exit code.
func (r *TerminalRun) Wait() (int, error) {
	<-r.ended
	return r.code, r.err
}

// Shell opens the login shell in a terminal. It is not a Run: the history
// keeps nothing of it.
func (c *Core) Shell(ctx context.Context, id string, size remote.Size, output io.Writer) (*remote.Terminal, error) {
	conn, err := c.conn(ctx, id)
	if err != nil {
		return nil, err
	}
	return conn.Terminal("", size, output)
}

// History returns the Machine's Runs, the newest first.
func (c *Core) History(id string) ([]store.Run, error) {
	return c.store.Runs(id)
}

// prepareRun checks the Action against its Kind and its confirmed pin, and
// returns the connection and the pult run command. The values cross encoded,
// so no login shell reads them (ADR 0002, amendment).
func (c *Core) prepareRun(ctx context.Context, id string, a action.Action, values map[string]string, kind action.Kind) (*remote.Conn, string, error) {
	if a.EffectiveKind() != kind {
		return nil, "", fmt.Errorf("%w: %s is %s", ErrWrongKind, a.ID, a.EffectiveKind())
	}
	m, err := c.store.Machine(id)
	if err != nil {
		return nil, "", err
	}
	if m.ActionPins[a.ID] != action.Pin(a) {
		return nil, "", fmt.Errorf("%w: %s", ErrNotConfirmed, a.ID)
	}
	args, err := action.RunArgs(a, values)
	if err != nil {
		return nil, "", invalid(err)
	}
	conn, err := c.conn(ctx, id)
	if err != nil {
		return nil, "", err
	}
	return conn, "pult " + strings.Join(args, " "), nil
}

// record adds a Run to the history. A Run the history cannot keep is still a
// Run that happened, so the store's fault does not change its result.
func (c *Core) record(id string, a action.Action, values map[string]string, start time.Time, code int, err error) {
	_ = c.store.AddRun(store.Run{
		MachineID: id,
		ActionID:  a.ID,
		Params:    values,
		Start:     start,
		Duration:  time.Since(start),
		ExitCode:  code,
		Fault:     fault(err),
	})
}

func fault(err error) string {
	switch {
	case err == nil:
		return ""
	case errors.Is(err, context.Canceled):
		return FaultStopped
	case errors.Is(err, remote.ErrConnectionLost):
		return FaultConnectionLost
	}
	return err.Error()
}
