package mobile

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/stevetosak/pult/action"
	"github.com/stevetosak/pult/core"
	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/internal/fakepult"
	"github.com/stevetosak/pult/internal/sshtest"
)

const wait = 5 * time.Second

// fixture is a Bridge Core with one Machine whose host key is pinned through
// the Bridge, as the app does it.
type fixture struct {
	core    *Core
	server  *sshtest.Server
	machine *fakepult.Machine
	events  *recorder
	id      string
}

func newFixture(t *testing.T, cfg sshtest.Config) *fixture {
	t.Helper()
	f := &fixture{machine: fakepult.New(fakepult.KeepAwake, fakepult.UnlockVault, fakepult.WaitForever), events: &recorder{}}
	cfg.Handler = f.machine.Handle
	f.server = sshtest.Start(t, cfg)
	c, err := open(core.Config{Dir: t.TempDir(), Events: eventsAdapter{f.events}, Keepalive: 100 * time.Millisecond, Grace: 100 * time.Millisecond})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { c.Close() })
	f.core = c
	var m machineJSON
	decode(t, must(c.AddMachine("laptop", f.server.Addr(), "operator")), &m)
	f.id = m.ID
	_, err = c.Connect(f.id).WaitResult()
	e := bridged(t, err, CodeUnpinned)
	if err := c.PinHostKey(f.id, string(mustJSON(t, e.Key))); err != nil {
		t.Fatalf("PinHostKey: %v", err)
	}
	return f
}

func (f *fixture) confirm(t *testing.T, actions ...action.Action) {
	t.Helper()
	for _, a := range actions {
		if err := f.core.ConfirmAction(f.id, string(mustJSON(t, a))); err != nil {
			t.Fatalf("ConfirmAction(%s): %v", a.ID, err)
		}
	}
}

func (f *fixture) history(t *testing.T) []runJSON {
	t.Helper()
	var runs []runJSON
	decode(t, must(f.core.History(f.id)), &runs)
	return runs
}

// recorder implements the Kotlin interfaces and records what they get.
type recorder struct {
	mu      sync.Mutex
	banners []string
	out     bytes.Buffer
	streams []int
	opened  chan struct{}
	started string // the Run id an output Run's Started got
	fail    error  // returned by every Write when set
}

func newRecorder() *recorder { return &recorder{opened: make(chan struct{})} }

func (r *recorder) Banner(machineID, text string) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.banners = append(r.banners, text)
	return nil
}

func (r *recorder) Write(data []byte) error { return r.write(Stdout, data) }

func (r *recorder) Opened() error {
	close(r.opened)
	return nil
}

func (r *recorder) write(stream int, data []byte) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.fail != nil {
		return r.fail
	}
	r.out.Write(data)
	r.streams = append(r.streams, stream)
	return nil
}

func (r *recorder) output() string {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.out.String()
}

func (r *recorder) seenBanners() []string {
	r.mu.Lock()
	defer r.mu.Unlock()
	return append([]string(nil), r.banners...)
}

// streamOutput is a recorder seen as an Output.
type streamOutput struct{ *recorder }

func (s streamOutput) Write(stream int, data []byte) error { return s.write(stream, data) }

func (s streamOutput) Started(runID string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.started = runID
	return nil
}

func must(text string, err error) string {
	if err != nil {
		panic(err)
	}
	return text
}

func mustJSON(t *testing.T, v any) []byte {
	t.Helper()
	b, err := json.Marshal(v)
	if err != nil {
		t.Fatal(err)
	}
	return b
}

func decode(t *testing.T, text string, v any) {
	t.Helper()
	if err := json.Unmarshal([]byte(text), v); err != nil {
		t.Fatalf("decode %q: %v", text, err)
	}
}

// bridged reads an error as Kotlin does and checks its code.
func bridged(t *testing.T, err error, code string) bridgeError {
	t.Helper()
	if err == nil {
		t.Fatalf("no error, want code %s", code)
	}
	var e bridgeError
	if jerr := json.Unmarshal([]byte(err.Error()), &e); jerr != nil {
		t.Fatalf("error text %q is not JSON: %v", err, jerr)
	}
	if e.Code != code {
		t.Fatalf("error = %s, want code %s", err, code)
	}
	return e
}

func waitFor(t *testing.T, ch <-chan struct{}, what string) {
	t.Helper()
	select {
	case <-ch:
	case <-time.After(wait):
		t.Fatalf("no %s within %s", what, wait)
	}
}

func TestPinFlowThroughTheBridge(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	if _, err := f.core.Connect(f.id).WaitResult(); err != nil {
		t.Fatalf("Connect after the pin: %v", err)
	}
	var machines []machineJSON
	decode(t, must(f.core.Machines()), &machines)
	if len(machines) != 1 || machines[0].HostKey == nil || !strings.HasPrefix(machines[0].HostKey.Fingerprint, "SHA256:") || machines[0].HostKey.Algorithm != "ssh-ed25519" {
		t.Errorf("Machines = %+v, want one with an ssh-ed25519 pin", machines)
	}
}

func TestPinHostKeyRefusesAKeyKotlinChanged(t *testing.T) {
	server := sshtest.Start(t, sshtest.Config{})
	c, err := open(core.Config{Dir: t.TempDir()})
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	var m machineJSON
	decode(t, must(c.AddMachine("laptop", server.Addr(), "operator")), &m)
	_, err = c.Connect(m.ID).WaitResult()
	key := *bridged(t, err, CodeUnpinned).Key

	if got := strings.Join(key.Groups, ""); "SHA256:"+got != key.Fingerprint || len(key.Groups[0]) != 4 {
		t.Errorf("groups %q do not spell the fingerprint %s in fours", key.Groups, key.Fingerprint)
	}
	other := key
	other.Fingerprint = "SHA256:AAAA"
	regrouped := key
	regrouped.Groups = append([]string{key.Groups[1], key.Groups[0]}, key.Groups[2:]...)
	extra := strings.Replace(string(mustJSON(t, key)), "{", `{"note":"x",`, 1)
	for name, text := range map[string]string{
		"another fingerprint": string(mustJSON(t, other)),
		"other groups":        string(mustJSON(t, regrouped)),
		"an unknown field":    extra,
		"not JSON":            "ssh-ed25519",
	} {
		t.Run(name, func(t *testing.T) { bridged(t, c.PinHostKey(m.ID, text), CodeInvalid) })
	}
	if err := c.PinHostKey(m.ID, string(mustJSON(t, key))); err != nil {
		t.Fatalf("PinHostKey with the key as given: %v", err)
	}
}

func TestChangedHostKeyCarriesBothKeys(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	other := sshtest.Start(t, sshtest.Config{HostKeys: sshtest.NewHostKeys(t), Handler: f.machine.Handle})
	var machines []machineJSON
	decode(t, must(f.core.Machines()), &machines)
	var m machineJSON
	decode(t, must(f.core.AddMachine("laptop", other.Addr(), "operator")), &m)
	if err := f.core.PinHostKey(m.ID, string(mustJSON(t, machines[0].HostKey))); err != nil {
		t.Fatal(err)
	}
	_, err := f.core.Actions(m.ID).WaitResult()
	e := bridged(t, err, CodeHostKeyChanged)
	if e.Pinned == nil || e.Key == nil || e.Pinned.Fingerprint != machines[0].HostKey.Fingerprint || e.Key.Fingerprint == e.Pinned.Fingerprint {
		t.Errorf("hostKeyChanged = %+v", e)
	}
}

func TestActionsConfirmRunAndHistory(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	text, err := f.core.Actions(f.id).WaitResult()
	if err != nil {
		t.Fatal(err)
	}
	// Kotlin keeps each "action" object as it came and passes it back.
	var listed []struct {
		Action json.RawMessage `json:"action"`
		Pin    string          `json:"pin"`
		State  string          `json:"state"`
	}
	decode(t, text, &listed)
	if len(listed) != 3 || listed[0].State != "new" || listed[0].Pin != action.Pin(fakepult.KeepAwake) {
		t.Fatalf("Actions = %s", text)
	}
	keepAwake := string(listed[0].Action)
	if err := f.core.ConfirmAction(f.id, keepAwake); err != nil {
		t.Fatal(err)
	}
	decode(t, must(f.core.Actions(f.id).WaitResult()), &listed)
	if listed[0].State != "confirmed" {
		t.Errorf("state after ConfirmAction = %s", listed[0].State)
	}

	out := newRecorder()
	result, err := f.core.Run(f.id, keepAwake, `{"hours":"3"}`, streamOutput{out}).WaitResult()
	if err != nil {
		t.Fatal(err)
	}
	if result != `{"exitCode":0}` || out.output() != "awake for 3 hours\n" {
		t.Errorf("Run = %s, output %q", result, out.output())
	}
	runs := f.history(t)
	if len(runs) != 1 || runs[0].ActionID != "keep-awake" || runs[0].Params["hours"] != "3" || runs[0].ExitCode != 0 || runs[0].Start == "" {
		t.Errorf("History = %+v", runs)
	}
	if len(runs) == 1 && out.started != runs[0].ID {
		t.Errorf("Started got %q, the history's Run is %q", out.started, runs[0].ID)
	}
}

func TestRunErrorsHaveTheirCodes(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	keepAwake := string(mustJSON(t, fakepult.KeepAwake))
	unlockVault := string(mustJSON(t, fakepult.UnlockVault))

	_, err := f.core.Run(f.id, keepAwake, "", nil).WaitResult()
	bridged(t, err, CodeNotConfirmed)

	f.confirm(t, fakepult.KeepAwake, fakepult.UnlockVault)
	_, err = f.core.Run(f.id, unlockVault, "", nil).WaitResult()
	bridged(t, err, CodeWrongKind)
	_, err = f.core.Run(f.id, keepAwake, `{"hours":"$(reboot)"}`, nil).WaitResult()
	if e := bridged(t, err, CodeInvalid); len(e.Faults) != 1 || e.Faults[0].Field != "hours" || e.Faults[0].Message == "" {
		t.Errorf("faults of a bad value = %+v, want one at hours", e.Faults)
	}
	_, err = f.core.Run(f.id, keepAwake, `{"hours":"3"} {}`, nil).WaitResult()
	bridged(t, err, CodeInvalid)
	_, err = f.core.Run(f.id, `{"id":"keep-awake","extra":1}`, "", nil).WaitResult()
	bridged(t, err, CodeInvalid)
	_, err = f.core.Run("0000000000000000", keepAwake, "", nil).WaitResult()
	bridged(t, err, CodeNotFound)
	bridged(t, f.core.ConfirmAction(f.id, `{"id":"Not An Id","title":"x","run":"x"}`), CodeInvalid)
	_, err = f.core.AddMachine(" ", "laptop", "operator")
	bridged(t, err, CodeInvalid)

	if got := f.machine.Received(); len(got) != 0 {
		t.Errorf("the Machine received %q", got)
	}
}

func TestCancelStopsAHeldLogin(t *testing.T) {
	hold := make(chan struct{})
	defer close(hold)
	f := newFixture(t, sshtest.Config{Banner: "check at https://example.com/a\n", Hold: hold})
	call := f.core.Actions(f.id)
	deadline := time.Now().Add(wait)
	for len(f.events.seenBanners()) == 0 && time.Now().Before(deadline) {
		time.Sleep(10 * time.Millisecond)
	}
	if got := f.events.seenBanners(); len(got) != 1 || got[0] != "check at https://example.com/a\n" {
		t.Fatalf("banners = %q", got)
	}
	call.Cancel()
	_, err := call.WaitResult()
	bridged(t, err, CodeStopped)
}

func TestCancelStopsARunAndTheHistoryKeepsIt(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.WaitForever)
	call := f.core.Run(f.id, string(mustJSON(t, fakepult.WaitForever)), "", nil)
	select {
	case <-f.machine.Started:
	case <-time.After(wait):
		t.Fatal("the Run did not start")
	}
	if runs := f.history(t); len(runs) != 1 || !runs[0].Running || runs[0].ID == "" {
		t.Errorf("History while the Run goes = %+v, want it running", runs)
	}
	call.Cancel()
	_, err := call.WaitResult()
	bridged(t, err, CodeStopped)
	if runs := f.history(t); len(runs) != 1 || runs[0].Fault != core.FaultStopped || runs[0].Running {
		t.Errorf("History = %+v", runs)
	}
}

func TestAChangedActionCarriesTheConfirmedOne(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.KeepAwake)
	changed := fakepult.KeepAwake
	changed.Run = "keep-awake --forever"
	f.machine.SetActions(changed, fakepult.UnlockVault)
	var listed []machineActionJSON
	decode(t, must(f.core.Actions(f.id).WaitResult()), &listed)
	if listed[0].State != core.PinChanged || listed[0].Confirmed == nil || listed[0].Confirmed.Run != fakepult.KeepAwake.Run || listed[0].Action.Run != changed.Run {
		t.Errorf("changed Action = %+v, want the confirmed Action beside it", listed[0])
	}
	if listed[1].State != core.PinNew || listed[1].Confirmed != nil {
		t.Errorf("new Action = %+v, want no confirmed Action", listed[1])
	}
}

func TestLostConnectionHasItsCode(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.WaitForever)
	call := f.core.Run(f.id, string(mustJSON(t, fakepult.WaitForever)), "", nil)
	<-f.machine.Started
	f.server.Drop()
	_, err := call.WaitResult()
	bridged(t, err, CodeConnectionLost)
}

func TestTerminalRunThroughTheBridge(t *testing.T) {
	hold := make(chan struct{})
	f := newFixture(t, sshtest.Config{Hold: hold})
	f.confirm(t, fakepult.UnlockVault)
	out := newRecorder()
	term := f.core.StartTerminalRun(f.id, string(mustJSON(t, fakepult.UnlockVault)), "", 24, 80, out)

	bridged(t, term.Write([]byte("early\n")), CodeInvalid) // the login is held
	if err := term.Resize(30, 100); err != nil {
		t.Fatalf("Resize before Opened: %v", err)
	}
	close(hold)
	waitFor(t, out.opened, "Opened")

	keys := []byte("secret\n")
	if err := term.Write(keys); err != nil {
		t.Fatal(err)
	}
	result, err := term.WaitResult()
	if err != nil {
		t.Fatal(err)
	}
	if result != `{"exitCode":0}` || !strings.Contains(out.output(), "unlocked") {
		t.Errorf("WaitResult = %s, output %q", result, out.output())
	}
	runs := f.history(t)
	if len(runs) != 1 || runs[0].ActionID != "unlock-vault" {
		t.Fatalf("History = %+v", runs)
	}
	if strings.Contains(fmt.Sprint(runs), "secret") {
		t.Errorf("the history holds terminal input: %+v", runs)
	}
}

// The terminal component reports its size once it is laid out, a moment
// after the terminal starts. A program that reads the size once at its start,
// as pinentry does, must get that size, not the one the terminal started with.
func TestTerminalOpensAtTheFirstReportedSize(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.UnlockVault)
	out := newRecorder()
	term := f.core.StartTerminalRun(f.id, string(mustJSON(t, fakepult.UnlockVault)), "", 24, 80, out)
	time.Sleep(50 * time.Millisecond) // the component's first layout
	if err := term.Resize(30, 100); err != nil {
		t.Fatal(err)
	}
	waitFor(t, out.opened, "Opened")
	if err := term.Write([]byte("secret\n")); err != nil {
		t.Fatal(err)
	}
	if _, err := term.WaitResult(); err != nil {
		t.Fatal(err)
	}
	if got := f.machine.StartSizes(); len(got) != 1 || got[0] != (sshtest.Size{Rows: 30, Cols: 100}) {
		t.Errorf("the program started at %v, want 30x100", got)
	}
}

// Without a reported size, the terminal opens at the size it started with.
func TestTerminalWithoutAReportedSizeOpensAtItsStartSize(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.UnlockVault)
	out := newRecorder()
	term := f.core.StartTerminalRun(f.id, string(mustJSON(t, fakepult.UnlockVault)), "", 24, 80, out)
	waitFor(t, out.opened, "Opened")
	if err := term.Write([]byte("secret\n")); err != nil {
		t.Fatal(err)
	}
	if _, err := term.WaitResult(); err != nil {
		t.Fatal(err)
	}
	if got := f.machine.StartSizes(); len(got) != 1 || got[0] != (sshtest.Size{Rows: 24, Cols: 80}) {
		t.Errorf("the program started at %v, want 24x80", got)
	}
}

func TestTerminalCloseStopsAHeldLogin(t *testing.T) {
	hold := make(chan struct{})
	defer close(hold)
	f := newFixture(t, sshtest.Config{Hold: hold})
	term := f.core.Shell(f.id, 24, 80, newRecorder())
	if err := term.Close(); err != nil {
		t.Fatal(err)
	}
	_, err := term.WaitResult()
	bridged(t, err, CodeStopped)
}

func TestShellOpensAndIsNotARun(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	out := newRecorder()
	term := f.core.Shell(f.id, 24, 80, out)
	waitFor(t, out.opened, "Opened")
	if _, err := term.WaitResult(); err != nil { // the fake Machine has no shell: exit 127
		t.Fatal(err)
	}
	if runs := f.history(t); len(runs) != 0 {
		t.Errorf("History = %+v, want none", runs)
	}
}

func TestFailingOutputCallbackEndsTheRunWithAnError(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	f.confirm(t, fakepult.KeepAwake)
	out := newRecorder()
	out.fail = errors.New("the screen is gone")
	_, err := f.core.Run(f.id, string(mustJSON(t, fakepult.KeepAwake)), "", streamOutput{out}).WaitResult()
	e := bridged(t, err, CodeInternal)
	if !strings.Contains(e.Message, "the screen is gone") {
		t.Errorf("message = %q", e.Message)
	}
}

func TestPanicBecomesAnError(t *testing.T) {
	err := guard(func() error { panic("broken") })
	e := bridged(t, err, CodePanic)
	if e.Message != "broken" || !strings.Contains(e.Detail, "goroutine") {
		t.Errorf("panic error = %+v", e)
	}
	call := startCall(func(ctx context.Context) (any, error) { panic("in a goroutine") })
	_, err = call.WaitResult()
	bridged(t, err, CodePanic)
}

func TestHandlesKotlinMadeItselfAreRefused(t *testing.T) {
	var c Core
	_, err := c.Machines()
	bridged(t, err, CodeInvalid)
	_, err = c.Connect("x").WaitResult()
	bridged(t, err, CodeInvalid)
	_, err = (&Call{}).WaitResult()
	bridged(t, err, CodeInvalid)
	var term Terminal
	bridged(t, term.Write([]byte("x")), CodeInvalid)
	bridged(t, term.Close(), CodeInvalid)
	_, err = term.WaitResult()
	bridged(t, err, CodeInvalid)
	(&Call{}).Cancel() // does nothing
}

func TestConnectFaultsHaveTheirCodes(t *testing.T) {
	f := newFixture(t, sshtest.Config{Refuse: true})
	_, err := f.core.Connect(f.id).WaitResult()
	if e := bridged(t, err, CodeLoginRefused); !strings.HasPrefix(e.Message, "login: ") {
		t.Errorf("message = %q, want the error as it came", e.Message)
	}

	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	closed := l.Addr().String()
	l.Close()
	var m machineJSON
	decode(t, must(f.core.AddMachine("gone", closed, "operator")), &m)
	_, err = f.core.Connect(m.ID).WaitResult()
	if e := bridged(t, err, CodeRefused); !strings.HasPrefix(e.Message, "dial tcp") {
		t.Errorf("message = %q, want the error as it came", e.Message)
	}

	// Each kind of the Core has its own code.
	for kind, code := range map[error]string{
		remote.ErrUnknownHost:  CodeUnknownHost,
		remote.ErrRefused:      CodeRefused,
		remote.ErrUnreachable:  CodeUnreachable,
		remote.ErrTimeout:      CodeTimeout,
		remote.ErrLoginRefused: CodeLoginRefused,
	} {
		bridged(t, toBridge(fmt.Errorf("connect: %w", kind)), code)
	}
}

func TestEditMachineThroughTheBridge(t *testing.T) {
	f := newFixture(t, sshtest.Config{})
	var m machineJSON
	decode(t, must(f.core.EditMachine(f.id, "desk", f.server.Addr(), "operator")), &m)
	if m.Name != "desk" || m.HostKey == nil {
		t.Errorf("EditMachine = %+v, want the new name and the pinned key", m)
	}
	_, err := f.core.EditMachine(f.id, "desk", "", "operator")
	bridged(t, err, CodeInvalid)
}
