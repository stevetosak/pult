package core_test

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/stevetosak/pult/action"
	"github.com/stevetosak/pult/core"
	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/core/store"
	"github.com/stevetosak/pult/internal/fakepult"
	"github.com/stevetosak/pult/internal/sshtest"
)

// discard is the output of a Run whose output a test does not read.
var discard = core.RunOutput{Stdout: io.Discard, Stderr: io.Discard}

const wait = 5 * time.Second

type banners struct {
	mu   sync.Mutex
	seen []string
}

func (b *banners) Banner(machineID, text string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.seen = append(b.seen, machineID+": "+text)
}

type fixture struct {
	core    *core.Core
	server  *sshtest.Server
	machine *fakepult.Machine
	id      string
}

// newFixture opens a Core with one Machine whose host key is pinned.
func newFixture(t *testing.T, cfg sshtest.Config) *fixture {
	t.Helper()
	f := &fixture{machine: fakepult.New(fakepult.KeepAwake, fakepult.UnlockVault, fakepult.WaitForever)}
	cfg.Handler = f.machine.Handle
	f.server = sshtest.Start(t, cfg)
	c, err := core.Open(core.Config{Dir: t.TempDir(), Keepalive: 100 * time.Millisecond, Grace: 100 * time.Millisecond})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { c.Close() })
	f.core = c
	m, err := c.AddMachine("laptop", f.server.Addr(), "operator")
	if err != nil {
		t.Fatal(err)
	}
	f.id = m.ID
	f.pinHostKey(t)
	return f
}

func (f *fixture) pinHostKey(t *testing.T) {
	t.Helper()
	var unpinned *remote.UnpinnedError
	if err := f.core.Connect(context.Background(), f.id); !errors.As(err, &unpinned) {
		t.Fatalf("first Connect = %v, want *remote.UnpinnedError", err)
	}
	if err := f.core.PinHostKey(f.id, unpinned.Key); err != nil {
		t.Fatal(err)
	}
}

func (f *fixture) confirm(t *testing.T, actions ...action.Action) {
	t.Helper()
	for _, a := range actions {
		if err := f.core.ConfirmAction(f.id, a); err != nil {
			t.Fatal(err)
		}
	}
}

func (f *fixture) history(t *testing.T) []store.Run {
	t.Helper()
	runs, err := f.core.History(f.id)
	if err != nil {
		t.Fatal(err)
	}
	return runs
}

func TestFirstConnectionPinsTheHostKey(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	if err := f.core.Connect(context.Background(), f.id); err != nil {
		t.Fatalf("Connect after the pin: %v", err)
	}
	machines, err := f.core.Machines()
	if err != nil {
		t.Fatal(err)
	}
	if pin := machines[0].HostKey; pin == nil || pin.Algorithm != "ssh-ed25519" {
		t.Errorf("stored pin = %+v, want an ssh-ed25519 key", pin)
	}
	if f.server.Logins() != 1 {
		t.Errorf("Logins = %d: the first connection must stop before the login", f.server.Logins())
	}
}

func TestChangedHostKeyStopsTheConnection(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	other := sshtest.Start(t, sshtest.Config{HostKeys: sshtest.NewHostKeys(t), Handler: f.machine.Handle})
	m, err := f.core.AddMachine("laptop", other.Addr(), "operator")
	if err != nil {
		t.Fatal(err)
	}
	machines, _ := f.core.Machines()
	pin, err := remote.ParseHostKey(machines[0].HostKey.Algorithm, machines[0].HostKey.Key)
	if err != nil {
		t.Fatal(err)
	}
	if err := f.core.PinHostKey(m.ID, pin); err != nil {
		t.Fatal(err)
	}

	var mismatch *remote.HostKeyMismatchError
	if _, err := f.core.Actions(context.Background(), m.ID); !errors.As(err, &mismatch) {
		t.Fatalf("Actions = %v, want *remote.HostKeyMismatchError", err)
	}
}

func TestBannersReachTheEvents(t *testing.T) {
	server := sshtest.Start(t, sshtest.Config{Banner: "check at https://example.com/a\n"})
	events := &banners{}
	c, err := core.Open(core.Config{Dir: t.TempDir(), Events: events})
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	m, err := c.AddMachine("laptop", server.Addr(), "operator")
	if err != nil {
		t.Fatal(err)
	}
	// The first connection stops at the host key, before the login and its
	// banner.
	var unpinned *remote.UnpinnedError
	if err := c.Connect(context.Background(), m.ID); !errors.As(err, &unpinned) {
		t.Fatalf("first Connect = %v", err)
	}
	if len(events.seen) != 0 {
		t.Errorf("banners before the pin = %q", events.seen)
	}
	c.PinHostKey(m.ID, unpinned.Key)
	if err := c.Connect(context.Background(), m.ID); err != nil {
		t.Fatal(err)
	}
	if want := []string{m.ID + ": check at https://example.com/a\n"}; !slices.Equal(events.seen, want) {
		t.Errorf("banners = %q, want %q", events.seen, want)
	}
}

func TestActionsShowTheirPinState(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	ctx := context.Background()
	f.confirm(t, fakepult.KeepAwake, fakepult.UnlockVault)
	changed := fakepult.KeepAwake
	changed.Title = "Stay awake"
	f.machine.SetActions(changed, fakepult.UnlockVault, fakepult.WaitForever)

	actions, err := f.core.Actions(ctx, f.id)
	if err != nil {
		t.Fatal(err)
	}
	got := map[string]core.PinState{}
	for _, a := range actions {
		got[a.Action.ID] = a.State
		if a.Pin != action.Pin(a.Action) {
			t.Errorf("%s: Pin = %s", a.Action.ID, a.Pin)
		}
		// Only a changed Action carries the Action as the Operator confirmed it.
		switch {
		case a.State == core.PinChanged && (a.Confirmed == nil || action.Pin(*a.Confirmed) != action.Pin(fakepult.KeepAwake)):
			t.Errorf("%s: Confirmed = %+v, want the Action as confirmed", a.Action.ID, a.Confirmed)
		case a.State != core.PinChanged && a.Confirmed != nil:
			t.Errorf("%s (%s): Confirmed = %+v, want nil", a.Action.ID, a.State, a.Confirmed)
		}
	}
	want := map[string]core.PinState{"keep-awake": core.PinChanged, "unlock-vault": core.PinConfirmed, "wait": core.PinNew}
	if fmt.Sprint(got) != fmt.Sprint(want) {
		t.Errorf("states = %v, want %v", got, want)
	}
}

func TestOneKeptConnection(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	for range 3 {
		if _, err := f.core.Actions(context.Background(), f.id); err != nil {
			t.Fatal(err)
		}
	}
	if f.server.Logins() != 1 {
		t.Errorf("Logins = %d, want 1", f.server.Logins())
	}
}

func TestRunRefusesAnUnconfirmedAction(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	if _, err := f.core.Run(context.Background(), f.id, fakepult.KeepAwake, nil, discard); !errors.Is(err, core.ErrNotConfirmed) {
		t.Errorf("Run before the confirmation = %v, want ErrNotConfirmed", err)
	}
	f.confirm(t, fakepult.KeepAwake)
	changed := fakepult.KeepAwake
	changed.Run = "rm -rf ~"

	if _, err := f.core.Run(context.Background(), f.id, changed, nil, discard); !errors.Is(err, core.ErrNotConfirmed) {
		t.Errorf("Run of a changed Action = %v, want ErrNotConfirmed", err)
	}
	if got := f.machine.Received(); len(got) != 0 {
		t.Errorf("the Machine received %q", got)
	}
	if runs := f.history(t); len(runs) != 0 {
		t.Errorf("history = %+v", runs)
	}
}

func TestRunRefusesTheOtherKind(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.KeepAwake, fakepult.UnlockVault)
	if _, err := f.core.Run(context.Background(), f.id, fakepult.UnlockVault, nil, discard); !errors.Is(err, core.ErrWrongKind) {
		t.Errorf("Run of a terminal Action = %v, want ErrWrongKind", err)
	}
	if _, err := f.core.StartTerminalRun(context.Background(), f.id, fakepult.KeepAwake, nil, remote.Size{Rows: 24, Cols: 80}, io.Discard); !errors.Is(err, core.ErrWrongKind) {
		t.Errorf("StartTerminalRun of an output Action = %v, want ErrWrongKind", err)
	}
}

func TestRunSendsTheValuesEncodedAndRecordsTheRun(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.KeepAwake)
	values := map[string]string{"hours": "3"}
	var stdout bytes.Buffer
	var started string

	code, err := f.core.Run(context.Background(), f.id, fakepult.KeepAwake, values, core.RunOutput{
		Stdout:  &stdout,
		Stderr:  io.Discard,
		Started: func(runID string) { started = runID },
	})
	if code != 0 || err != nil {
		t.Fatalf("Run = %d, %v", code, err)
	}
	if stdout.String() != "awake for 3 hours\n" {
		t.Errorf("stdout = %q", stdout.String())
	}
	args, _ := action.RunArgs(fakepult.KeepAwake, values)
	if got, want := f.machine.Received(), []string{"pult " + strings.Join(args, " ")}; !slices.Equal(got, want) {
		t.Errorf("the Machine received %q, want %q", got, want)
	}
	runs := f.history(t)
	if len(runs) != 1 || runs[0].ActionID != "keep-awake" || runs[0].Params["hours"] != "3" || runs[0].ExitCode != 0 || runs[0].Fault != "" {
		t.Errorf("history = %+v", runs)
	}
	if len(runs) == 1 && started != runs[0].ID {
		t.Errorf("Started got %q, the history's Run is %q", started, runs[0].ID)
	}
}

func TestRunRefusesABadValueOnThePhone(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.KeepAwake)
	if _, err := f.core.Run(context.Background(), f.id, fakepult.KeepAwake, map[string]string{"hours": "$(reboot)"}, discard); !errors.Is(err, core.ErrInvalid) {
		t.Fatalf("Run with a bad value = %v, want core.ErrInvalid", err)
	}
	if got := f.machine.Received(); len(got) != 0 {
		t.Errorf("the Machine received %q", got)
	}
}

func TestTerminalRun(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.UnlockVault)
	outR, outW := io.Pipe()
	run, err := f.core.StartTerminalRun(context.Background(), f.id, fakepult.UnlockVault, nil, remote.Size{Rows: 24, Cols: 80}, outW)
	if err != nil {
		t.Fatal(err)
	}
	prompt := make([]byte, len("Master password: "))
	if _, err := io.ReadFull(outR, prompt); err != nil {
		t.Fatal(err)
	}
	go io.Copy(io.Discard, outR)
	if _, err := run.Write([]byte("a secret\n")); err != nil {
		t.Fatal(err)
	}
	if code, err := run.Wait(); code != 0 || err != nil {
		t.Errorf("Wait = %d, %v", code, err)
	}
	runs := f.history(t)
	if len(runs) != 1 || runs[0].ActionID != "unlock-vault" || runs[0].ExitCode != 0 {
		t.Errorf("history = %+v", runs)
	}
	if raw, _ := json.Marshal(runs); bytes.Contains(raw, []byte("a secret")) {
		t.Error("the history keeps terminal input")
	}
}

func TestShellIsNotARun(t *testing.T) {
	server := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit { return sshtest.Exit{} }})
	c, err := core.Open(core.Config{Dir: t.TempDir()})
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	m, _ := c.AddMachine("laptop", server.Addr(), "operator")
	var unpinned *remote.UnpinnedError
	errors.As(c.Connect(context.Background(), m.ID), &unpinned)
	c.PinHostKey(m.ID, unpinned.Key)

	shell, err := c.Shell(context.Background(), m.ID, remote.Size{Rows: 24, Cols: 80}, io.Discard)
	if err != nil {
		t.Fatal(err)
	}
	shell.Wait()
	if runs, _ := c.History(m.ID); len(runs) != 0 {
		t.Errorf("history = %+v", runs)
	}
}

func TestLostConnectionIsRecordedAndTheNextUseConnectsAgain(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.WaitForever)
	ran := make(chan error, 1)
	go func() {
		_, err := f.core.Run(context.Background(), f.id, fakepult.WaitForever, nil, discard)
		ran <- err
	}()
	select {
	case <-f.machine.Started:
	case <-time.After(wait):
		t.Fatal("the Run did not start")
	}

	f.server.Drop()
	select {
	case err := <-ran:
		if !errors.Is(err, remote.ErrConnectionLost) {
			t.Errorf("Run = %v, want ErrConnectionLost", err)
		}
	case <-time.After(wait):
		t.Fatal("the Run did not end")
	}
	runs := f.history(t)
	if len(runs) != 1 || runs[0].ExitCode != remote.NoExit || runs[0].Fault != core.FaultConnectionLost {
		t.Errorf("history = %+v", runs)
	}

	if _, err := f.core.Actions(context.Background(), f.id); err != nil {
		t.Fatalf("Actions after the loss: %v", err)
	}
	if f.server.Logins() != 2 {
		t.Errorf("Logins = %d, want 2", f.server.Logins())
	}
	if n := len(f.history(t)); n != 1 {
		t.Errorf("history has %d Runs: the lost Run started again", n)
	}
}

func TestStoppedRunIsRecorded(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.WaitForever)
	ctx, cancel := context.WithCancel(context.Background())
	go func() {
		<-f.machine.Started
		cancel()
	}()
	if _, err := f.core.Run(ctx, f.id, fakepult.WaitForever, nil, discard); !errors.Is(err, context.Canceled) {
		t.Fatalf("Run = %v, want context.Canceled", err)
	}
	if runs := f.history(t); len(runs) != 1 || runs[0].Fault != core.FaultStopped || runs[0].Open {
		t.Errorf("history = %+v", runs)
	}
}

func TestARunIsInTheHistoryWhileItGoes(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.WaitForever)
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() {
		defer close(done)
		f.core.Run(ctx, f.id, fakepult.WaitForever, nil, discard)
	}()
	<-f.machine.Started
	runs := f.history(t)
	if len(runs) != 1 || !runs[0].Open || runs[0].ID == "" || runs[0].ExitCode != remote.NoExit {
		t.Fatalf("history while the Run goes = %+v, want one open Run", runs)
	}
	id := runs[0].ID
	cancel()
	<-done
	if runs := f.history(t); len(runs) != 1 || runs[0].Open || runs[0].ID != id {
		t.Errorf("history after the end = %+v, want the same Run, ended", runs)
	}
}

func TestOpenEndsRunsAnEarlierProcessLeftOpen(t *testing.T) {
	dir := t.TempDir()
	files, err := store.OpenFiles(dir)
	if err != nil {
		t.Fatal(err)
	}
	if err := files.AddRun(store.Run{ID: "r1", MachineID: "m1", ActionID: "wait", ExitCode: remote.NoExit, Open: true}); err != nil {
		t.Fatal(err)
	}
	c, err := core.Open(core.Config{Dir: dir})
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	runs, err := c.History("m1")
	if err != nil {
		t.Fatal(err)
	}
	if len(runs) != 1 || runs[0].Open || runs[0].Fault != core.FaultEndedWithApp {
		t.Errorf("history after Open = %+v, want the Run ended with the app", runs)
	}
}

func TestRemoveMachine(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	if _, err := f.core.Actions(context.Background(), f.id); err != nil {
		t.Fatal(err)
	}
	if err := f.core.RemoveMachine(f.id); err != nil {
		t.Fatal(err)
	}
	if machines, _ := f.core.Machines(); len(machines) != 0 {
		t.Errorf("Machines = %+v", machines)
	}
	if _, err := f.core.Actions(context.Background(), f.id); !errors.Is(err, store.ErrNotFound) {
		t.Errorf("Actions after the removal = %v, want ErrNotFound", err)
	}
}

func TestAddMachineAddress(t *testing.T) {
	c, err := core.Open(core.Config{Dir: t.TempDir()})
	if err != nil {
		t.Fatal(err)
	}
	for _, tc := range []struct{ in, want string }{
		{"laptop", "laptop:22"},
		{"192.0.2.10", "192.0.2.10:22"},
		{"192.0.2.10:2222", "192.0.2.10:2222"},
		{"2001:db8::1", "[2001:db8::1]:22"},
		{"[2001:db8::1]", "[2001:db8::1]:22"},
		{"[2001:db8::1]:2222", "[2001:db8::1]:2222"},
	} {
		m, err := c.AddMachine("m", tc.in, "operator")
		if err != nil || m.Address != tc.want {
			t.Errorf("AddMachine(%q) = %q, %v; want %q", tc.in, m.Address, err, tc.want)
		}
	}
	for _, bad := range []string{"", ":22", "[]"} {
		if _, err := c.AddMachine("m", bad, "operator"); !errors.Is(err, core.ErrInvalid) {
			t.Errorf("AddMachine(%q) = %v, want core.ErrInvalid", bad, err)
		}
	}
	if _, err := c.AddMachine(" ", "laptop", "operator"); !errors.Is(err, core.ErrInvalid) {
		t.Errorf("AddMachine with no name = %v, want core.ErrInvalid", err)
	}
}

func TestConfirmActionRefusesAnInvalidAction(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	bad := fakepult.KeepAwake
	bad.ID = "Not An Id"
	err := f.core.ConfirmAction(f.id, bad)
	if !errors.Is(err, core.ErrInvalid) {
		t.Fatalf("ConfirmAction = %v, want core.ErrInvalid", err)
	}
	if strings.HasPrefix(err.Error(), core.ErrInvalid.Error()) {
		t.Errorf("error text %q: the mark must not change the text", err)
	}
}

func TestEditMachineKeepsThePins(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	ctx := context.Background()
	f.confirm(t, fakepult.KeepAwake)
	if err := f.core.Connect(ctx, f.id); err != nil {
		t.Fatal(err)
	}

	// A new name keeps the connection.
	m, err := f.core.EditMachine(f.id, " desk ", f.server.Addr(), "operator")
	if err != nil {
		t.Fatal(err)
	}
	if m.Name != "desk" || m.HostKey == nil || m.ActionPins["keep-awake"].Pin == "" {
		t.Fatalf("EditMachine = %+v, want the new name and both pins", m)
	}
	if err := f.core.Connect(ctx, f.id); err != nil || f.server.Logins() != 1 {
		t.Errorf("Connect after a new name = %v with %d logins, want the kept connection", err, f.server.Logins())
	}

	// At another address, the pinned key stops a system that is not the Machine.
	other := sshtest.Start(t, sshtest.Config{HostKeys: sshtest.NewHostKeys(t), Handler: f.machine.Handle})
	if _, err := f.core.EditMachine(f.id, "desk", other.Addr(), "operator"); err != nil {
		t.Fatal(err)
	}
	var mismatch *remote.HostKeyMismatchError
	if err := f.core.Connect(ctx, f.id); !errors.As(err, &mismatch) {
		t.Fatalf("Connect at another address = %v, want *remote.HostKeyMismatchError", err)
	}

	// Back at the Machine's address, it connects, and the Action is still confirmed.
	if _, err := f.core.EditMachine(f.id, "desk", f.server.Addr(), "operator"); err != nil {
		t.Fatal(err)
	}
	actions, err := f.core.Actions(ctx, f.id)
	if err != nil {
		t.Fatal(err)
	}
	for _, a := range actions {
		if a.Action.ID == "keep-awake" && a.State != core.PinConfirmed {
			t.Errorf("keep-awake is %s after the edits, want confirmed", a.State)
		}
	}
}

func TestEditMachineChecksLikeAdd(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	if _, err := f.core.EditMachine(f.id, " ", "laptop", "operator"); !errors.Is(err, core.ErrInvalid) {
		t.Errorf("EditMachine with no name = %v, want core.ErrInvalid", err)
	}
	if _, err := f.core.EditMachine(f.id, "laptop", ":22", "operator"); !errors.Is(err, core.ErrInvalid) {
		t.Errorf("EditMachine with no host = %v, want core.ErrInvalid", err)
	}
	machines, _ := f.core.Machines()
	if machines[0].Name != "laptop" || machines[0].Address != f.server.Addr() {
		t.Errorf("a refused edit changed the Machine: %+v", machines[0])
	}
	m, err := f.core.EditMachine(f.id, "laptop", "laptop", "operator")
	if err != nil || m.Address != "laptop:22" {
		t.Errorf("EditMachine address = %q, %v; want laptop:22", m.Address, err)
	}
	if _, err := f.core.EditMachine("nope", "laptop", "laptop", "operator"); !errors.Is(err, store.ErrNotFound) {
		t.Errorf("EditMachine of an unknown id = %v, want store.ErrNotFound", err)
	}
}
