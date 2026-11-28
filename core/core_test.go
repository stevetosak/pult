package core_test

import (
	"bufio"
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
	"github.com/stevetosak/pult/core/internal/sshtest"
	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/core/store"
)

const wait = 5 * time.Second

var (
	keepAwake = action.Action{
		ID: "keep-awake", Title: "Keep awake", Run: "keep-awake",
		Params: []action.Param{{Name: "hours", Title: "Hours", Type: action.TypeInt, Min: ptr[int64](1), Max: ptr[int64](12), Default: ptr("2")}},
	}
	unlockVault = action.Action{
		ID: "unlock-vault", Title: "Unlock the vault", Kind: action.KindTerminal, Run: "rbw unlock",
	}
	waitForever = action.Action{ID: "wait", Title: "Wait", Run: "sleep 600"}
)

func ptr[T any](v T) *T { return &v }

// fakeMachine answers what the Core sends to pult on a Machine.
type fakeMachine struct {
	mu       sync.Mutex
	actions  []action.Action
	commands []string
	started  chan string // the id of each Action as its run starts
}

func newFakeMachine(actions ...action.Action) *fakeMachine {
	return &fakeMachine{actions: actions, started: make(chan string, 8)}
}

func (f *fakeMachine) setActions(actions ...action.Action) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.actions = actions
}

func (f *fakeMachine) received() []string {
	f.mu.Lock()
	defer f.mu.Unlock()
	return slices.Clone(f.commands)
}

func (f *fakeMachine) handle(s *sshtest.Session) sshtest.Exit {
	f.mu.Lock()
	f.commands = append(f.commands, s.Command)
	listing := action.Listing{Version: action.FileVersion, Actions: f.actions}
	f.mu.Unlock()

	if s.Command == "pult list --json" {
		json.NewEncoder(s.Stdout).Encode(listing)
		return sshtest.Exit{}
	}
	// pult run <id> --expect <pin> [--params <values>]
	args := strings.Fields(s.Command)
	if len(args) < 5 || args[0] != "pult" || args[1] != "run" {
		return sshtest.Exit{Code: 127}
	}
	i := slices.IndexFunc(listing.Actions, func(a action.Action) bool { return a.ID == args[2] })
	if i < 0 || action.Pin(listing.Actions[i]) != args[4] {
		fmt.Fprintln(s.Stderr, "pult: the Action changed")
		return sshtest.Exit{Code: 125}
	}
	values := map[string]string{}
	if len(args) == 7 {
		values, _ = action.DecodeValues(args[6])
	}
	f.started <- args[2]
	switch args[2] {
	case keepAwake.ID:
		fmt.Fprintf(s.Stdout, "awake for %s hours\n", values["hours"])
	case unlockVault.ID:
		fmt.Fprint(s.Stdout, "Master password: ")
		bufio.NewReader(s.Stdin).ReadString('\n')
		fmt.Fprintln(s.Stdout, "unlocked")
	case waitForever.ID:
		<-s.Done
	}
	return sshtest.Exit{}
}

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
	machine *fakeMachine
	id      string
}

// newFixture opens a Core with one Machine whose host key is pinned.
func newFixture(t *testing.T, cfg sshtest.Config) *fixture {
	t.Helper()
	f := &fixture{machine: newFakeMachine(keepAwake, unlockVault, waitForever)}
	cfg.Handler = f.machine.handle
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
	other := sshtest.Start(t, sshtest.Config{HostKeys: sshtest.NewHostKeys(t), Handler: f.machine.handle})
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
	f.confirm(t, keepAwake, unlockVault)
	changed := keepAwake
	changed.Title = "Stay awake"
	f.machine.setActions(changed, unlockVault, waitForever)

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
	if _, err := f.core.Run(context.Background(), f.id, keepAwake, nil, io.Discard, io.Discard); !errors.Is(err, core.ErrNotConfirmed) {
		t.Errorf("Run before the confirmation = %v, want ErrNotConfirmed", err)
	}
	f.confirm(t, keepAwake)
	changed := keepAwake
	changed.Run = "rm -rf ~"

	if _, err := f.core.Run(context.Background(), f.id, changed, nil, io.Discard, io.Discard); !errors.Is(err, core.ErrNotConfirmed) {
		t.Errorf("Run of a changed Action = %v, want ErrNotConfirmed", err)
	}
	if got := f.machine.received(); len(got) != 0 {
		t.Errorf("the Machine received %q", got)
	}
	if runs := f.history(t); len(runs) != 0 {
		t.Errorf("history = %+v", runs)
	}
}

func TestRunRefusesTheOtherKind(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, keepAwake, unlockVault)
	if _, err := f.core.Run(context.Background(), f.id, unlockVault, nil, io.Discard, io.Discard); !errors.Is(err, core.ErrWrongKind) {
		t.Errorf("Run of a terminal Action = %v, want ErrWrongKind", err)
	}
	if _, err := f.core.StartTerminalRun(context.Background(), f.id, keepAwake, nil, remote.Size{Rows: 24, Cols: 80}, io.Discard); !errors.Is(err, core.ErrWrongKind) {
		t.Errorf("StartTerminalRun of an output Action = %v, want ErrWrongKind", err)
	}
}

func TestRunSendsTheValuesEncodedAndRecordsTheRun(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, keepAwake)
	values := map[string]string{"hours": "3"}
	var stdout bytes.Buffer

	code, err := f.core.Run(context.Background(), f.id, keepAwake, values, &stdout, io.Discard)
	if code != 0 || err != nil {
		t.Fatalf("Run = %d, %v", code, err)
	}
	if stdout.String() != "awake for 3 hours\n" {
		t.Errorf("stdout = %q", stdout.String())
	}
	args, _ := action.RunArgs(keepAwake, values)
	if got, want := f.machine.received(), []string{"pult " + strings.Join(args, " ")}; !slices.Equal(got, want) {
		t.Errorf("the Machine received %q, want %q", got, want)
	}
	runs := f.history(t)
	if len(runs) != 1 || runs[0].ActionID != "keep-awake" || runs[0].Params["hours"] != "3" || runs[0].ExitCode != 0 || runs[0].Fault != "" {
		t.Errorf("history = %+v", runs)
	}
}

func TestRunRefusesABadValueOnThePhone(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, keepAwake)
	if _, err := f.core.Run(context.Background(), f.id, keepAwake, map[string]string{"hours": "$(reboot)"}, io.Discard, io.Discard); err == nil {
		t.Fatal("Run with a bad value succeeded")
	}
	if got := f.machine.received(); len(got) != 0 {
		t.Errorf("the Machine received %q", got)
	}
}

func TestTerminalRun(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, unlockVault)
	outR, outW := io.Pipe()
	run, err := f.core.StartTerminalRun(context.Background(), f.id, unlockVault, nil, remote.Size{Rows: 24, Cols: 80}, outW)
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
	f.confirm(t, waitForever)
	ran := make(chan error, 1)
	go func() {
		_, err := f.core.Run(context.Background(), f.id, waitForever, nil, io.Discard, io.Discard)
		ran <- err
	}()
	select {
	case <-f.machine.started:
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
	f.confirm(t, waitForever)
	ctx, cancel := context.WithCancel(context.Background())
	go func() {
		<-f.machine.started
		cancel()
	}()
	if _, err := f.core.Run(ctx, f.id, waitForever, nil, io.Discard, io.Discard); !errors.Is(err, context.Canceled) {
		t.Fatalf("Run = %v, want context.Canceled", err)
	}
	if runs := f.history(t); len(runs) != 1 || runs[0].Fault != core.FaultStopped {
		t.Errorf("history = %+v", runs)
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
		if _, err := c.AddMachine("m", bad, "operator"); err == nil {
			t.Errorf("AddMachine(%q) succeeded", bad)
		}
	}
	if _, err := c.AddMachine(" ", "laptop", "operator"); err == nil {
		t.Error("AddMachine with no name succeeded")
	}
}
