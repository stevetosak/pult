// Package fakepult is a Machine for the tests of the Core and the Bridge: an
// sshtest handler that answers what the Core sends to pult on a Machine
// (`pult list --json` and `pult run`), with three example Actions.
package fakepult

import (
	"bufio"
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"sync"

	"github.com/stevetosak/pult/action"
	"github.com/stevetosak/pult/internal/sshtest"
)

// The example Actions and what their runs do.
var (
	// KeepAwake prints "awake for <hours> hours".
	KeepAwake = action.Action{
		ID: "keep-awake", Title: "Keep awake", Run: "keep-awake",
		Params: []action.Param{{Name: "hours", Title: "Hours", Type: action.TypeInt, Min: ptr[int64](1), Max: ptr[int64](12), Default: ptr("2")}},
	}
	// UnlockVault prompts, reads one line from its terminal and prints
	// "unlocked".
	UnlockVault = action.Action{
		ID: "unlock-vault", Title: "Unlock the vault", Kind: action.KindTerminal, Run: "rbw unlock",
	}
	// WaitForever runs until its session ends.
	WaitForever = action.Action{ID: "wait", Title: "Wait", Run: "sleep 600"}
)

func ptr[T any](v T) *T { return &v }

// Machine answers the Core as pult does. Its methods are safe for concurrent
// use.
type Machine struct {
	mu       sync.Mutex
	actions  []action.Action
	commands []string
	sizes    []sshtest.Size
	// Started receives the id of each Action as its run starts.
	Started chan string
}

// New returns a Machine that lists the given Actions.
func New(actions ...action.Action) *Machine {
	return &Machine{actions: actions, Started: make(chan string, 8)}
}

// SetActions changes what the Machine lists, as an edit of its Action file
// does.
func (m *Machine) SetActions(actions ...action.Action) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.actions = actions
}

// Received returns each command the Machine received, in order.
func (m *Machine) Received() []string {
	m.mu.Lock()
	defer m.mu.Unlock()
	return slices.Clone(m.commands)
}

// StartSizes returns the terminal size of each terminal Run as it started,
// the size a program that reads it once at its start (pinentry) draws for.
func (m *Machine) StartSizes() []sshtest.Size {
	m.mu.Lock()
	defer m.mu.Unlock()
	return slices.Clone(m.sizes)
}

// Handle is the sshtest handler.
func (m *Machine) Handle(s *sshtest.Session) sshtest.Exit {
	m.mu.Lock()
	m.commands = append(m.commands, s.Command)
	listing := action.Listing{Version: action.FileVersion, Actions: m.actions}
	m.mu.Unlock()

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
	if s.PTY != nil {
		m.mu.Lock()
		m.sizes = append(m.sizes, s.PTY.Size)
		m.mu.Unlock()
	}
	m.Started <- args[2]
	switch args[2] {
	case KeepAwake.ID:
		fmt.Fprintf(s.Stdout, "awake for %s hours\n", values["hours"])
	case UnlockVault.ID:
		fmt.Fprint(s.Stdout, "Master password: ")
		bufio.NewReader(s.Stdin).ReadString('\n')
		fmt.Fprintln(s.Stdout, "unlocked")
	case WaitForever.ID:
		<-s.Done
	}
	return sshtest.Exit{}
}
