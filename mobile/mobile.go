// Package mobile is the Bridge: the package gomobile binds, through which the
// Android app reaches the Core (ADR 0001, ADR 0005). It passes simple types and
// holds no logic of its own:
//
//   - Structured values cross as JSON text, in the shapes of json.go.
//   - A call over the network returns a Call or a Terminal at once; Cancel or
//     Close stops it, also during a login that waits for a check.
//   - Every error is the JSON text of a bridgeError with a code (errors.go).
//   - Output comes back through interfaces that Kotlin implements (output.go).
//   - Kotlin passes back the Action and host key JSON it got, unchanged; the
//     Core reads and checks them again.
//   - Every exported call and goroutine turns a panic into a CodePanic error.
package mobile

import (
	"context"

	"github.com/stevetosak/pult/core"
	"github.com/stevetosak/pult/core/remote"
)

// Version returns the version of the Core the app was built with.
func Version() string {
	return core.Version()
}

// Core is the app's Core, opened once for the app's process.
type Core struct {
	core *core.Core
}

// Open opens the Core on the app's private directory. events may be nil.
func Open(dir string, events Events) (*Core, error) {
	cfg := core.Config{Dir: dir}
	if events != nil {
		cfg.Events = eventsAdapter{events}
	}
	return open(cfg)
}

func open(cfg core.Config) (c *Core, err error) {
	err = guard(func() error {
		opened, err := core.Open(cfg)
		c = &Core{core: opened}
		return err
	})
	if err != nil {
		return nil, err
	}
	return c, nil
}

// do runs a local call: it checks the handle, maps the error and turns a
// panic into an error.
func (c *Core) do(fn func(*core.Core) error) error {
	return guard(func() error {
		if c.core == nil {
			return invalidf("a Core comes from Open")
		}
		return fn(c.core)
	})
}

// doJSON is do for a call with a result.
func (c *Core) doJSON(fn func(*core.Core) (any, error)) (string, error) {
	return guardJSON(func() (any, error) {
		if c.core == nil {
			return nil, invalidf("a Core comes from Open")
		}
		return fn(c.core)
	})
}

// Close closes every connection.
func (c *Core) Close() error {
	return c.do(func(cc *core.Core) error { return cc.Close() })
}

// Machines returns the Machines as a JSON array, in the order they were added.
func (c *Core) Machines() (string, error) {
	return c.doJSON(func(cc *core.Core) (any, error) {
		machines, err := cc.Machines()
		if err != nil {
			return nil, err
		}
		out := make([]machineJSON, len(machines))
		for i, m := range machines {
			if out[i], err = newMachineJSON(m); err != nil {
				return nil, err
			}
		}
		return out, nil
	})
}

// AddMachine adds a Machine that logs in with no key, and returns it as JSON.
// It has no host key pin until the Operator confirms one (Connect, then
// PinHostKey).
func (c *Core) AddMachine(name, address, user string) (string, error) {
	return c.doJSON(func(cc *core.Core) (any, error) {
		m, err := cc.AddMachine(name, address, user)
		if err != nil {
			return nil, err
		}
		return newMachineJSON(m)
	})
}

// EditMachine changes a Machine's name, address and user, and returns it as
// JSON. Its host key pin and Action pins stay.
func (c *Core) EditMachine(id, name, address, user string) (string, error) {
	return c.doJSON(func(cc *core.Core) (any, error) {
		m, err := cc.EditMachine(id, name, address, user)
		if err != nil {
			return nil, err
		}
		return newMachineJSON(m)
	})
}

// RemoveMachine forgets the Machine and its pins.
func (c *Core) RemoveMachine(id string) error {
	return c.do(func(cc *core.Core) error { return cc.RemoveMachine(id) })
}

// PinHostKey stores the host key the Operator confirmed: the key JSON of a
// CodeUnpinned error, unchanged.
func (c *Core) PinHostKey(id, keyJSON string) error {
	return c.do(func(cc *core.Core) error {
		key, err := decodeHostKey(keyJSON)
		if err != nil {
			return err
		}
		return cc.PinHostKey(id, key)
	})
}

// ConfirmAction stores the pin of the Action as the Operator saw it: the
// "action" object of an Actions result, unchanged.
func (c *Core) ConfirmAction(id, actionJSON string) error {
	return c.do(func(cc *core.Core) error {
		a, err := decodeAction(actionJSON)
		if err != nil {
			return err
		}
		return cc.ConfirmAction(id, a)
	})
}

// History returns the Machine's Runs as a JSON array, the newest first. It
// holds no output and no terminal input.
func (c *Core) History(id string) (string, error) {
	return c.doJSON(func(cc *core.Core) (any, error) {
		runs, err := cc.History(id)
		if err != nil {
			return nil, err
		}
		out := make([]runJSON, len(runs))
		for i, r := range runs {
			out[i] = newRunJSON(r)
		}
		return out, nil
	})
}

// call starts a network call on the Core.
func (c *Core) call(fn func(ctx context.Context, cc *core.Core) (any, error)) *Call {
	return startCall(func(ctx context.Context) (any, error) {
		if c.core == nil {
			return nil, invalidf("a Core comes from Open")
		}
		return fn(ctx, c.core)
	})
}

// Connect connects to the Machine; its result is {}. A Machine with no host
// key pin ends with a CodeUnpinned error that holds the key it showed.
func (c *Core) Connect(id string) *Call {
	return c.call(func(ctx context.Context, cc *core.Core) (any, error) {
		return struct{}{}, cc.Connect(ctx, id)
	})
}

// Actions reads the Machine's Actions; its result is a JSON array of
// {"action", "pin", "state"}, in the order of the Machine's Action file.
func (c *Core) Actions(id string) *Call {
	return c.call(func(ctx context.Context, cc *core.Core) (any, error) {
		actions, err := cc.Actions(ctx, id)
		if err != nil {
			return nil, err
		}
		out := make([]machineActionJSON, len(actions))
		for i, a := range actions {
			out[i] = machineActionJSON{Action: a.Action, Pin: a.Pin, State: a.State, Confirmed: a.Confirmed}
		}
		return out, nil
	})
}

// Run runs an Action of the Kind output and streams its output to out (which
// may be nil); its result is {"exitCode":n}. valuesJSON is a JSON object of
// strings, or "" for none.
func (c *Core) Run(id, actionJSON, valuesJSON string, out Output) *Call {
	return c.call(func(ctx context.Context, cc *core.Core) (any, error) {
		a, err := decodeAction(actionJSON)
		if err != nil {
			return nil, err
		}
		values, err := decodeValues(valuesJSON)
		if err != nil {
			return nil, err
		}
		outs := &outputs{out: out}
		code, err := cc.Run(ctx, id, a, values, core.RunOutput{Stdout: outs.writer(Stdout), Stderr: outs.writer(Stderr), Started: outs.started})
		if err != nil {
			return nil, withExitCode(toBridge(err), code)
		}
		return exitJSON{ExitCode: code}, nil
	})
}

// StartTerminalRun starts an Action of the Kind terminal in a terminal of the
// given size. The history keeps the Run, never what is typed into it.
func (c *Core) StartTerminalRun(id, actionJSON, valuesJSON string, rows, cols int, out TerminalOutput) *Terminal {
	return startTerminal(rows, cols, out, func(ctx context.Context, size remote.Size, output *terminalWriter) (terminalSession, error) {
		if c.core == nil {
			return nil, invalidf("a Core comes from Open")
		}
		a, err := decodeAction(actionJSON)
		if err != nil {
			return nil, err
		}
		values, err := decodeValues(valuesJSON)
		if err != nil {
			return nil, err
		}
		run, err := c.core.StartTerminalRun(ctx, id, a, values, size, output)
		if err != nil {
			return nil, err // a nil *TerminalRun is not a nil terminalSession
		}
		return run, nil
	})
}

// Shell opens the Machine's login shell in a terminal. It is not a Run: the
// history keeps nothing of it.
func (c *Core) Shell(id string, rows, cols int, out TerminalOutput) *Terminal {
	return startTerminal(rows, cols, out, func(ctx context.Context, size remote.Size, output *terminalWriter) (terminalSession, error) {
		if c.core == nil {
			return nil, invalidf("a Core comes from Open")
		}
		shell, err := c.core.Shell(ctx, id, size, output)
		if err != nil {
			return nil, err
		}
		return shell, nil
	})
}
