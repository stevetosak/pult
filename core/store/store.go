// Package store keeps what the Core must remember between starts of the app:
// the Machines with their pins, and the history of the Runs.
package store

import (
	"errors"
	"time"
)

// ErrNotFound is returned for a Machine id the store does not hold.
var ErrNotFound = errors.New("machine not found")

// Machine is a computer the Operator added, with what the Operator confirmed
// about it.
type Machine struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Address string `json:"address"` // host:port; an IP address or a name
	User    string `json:"user"`
	Login   string `json:"login"` // how the Core logs in, for example "none"

	// HostKey is the host key pin, nil until the Operator confirms a key.
	HostKey *HostKeyPin `json:"hostKey,omitempty"`
	// ActionPins holds the confirmed Action pin for each Action id.
	ActionPins map[string]string `json:"actionPins,omitempty"`
}

// HostKeyPin is the host key the Operator confirmed for a Machine: the host
// key algorithm the Core offers on each connection, and the key itself in the
// SSH wire form.
type HostKeyPin struct {
	Algorithm string `json:"algorithm"`
	Key       []byte `json:"key"`
}

// Run is one execution of an Action, as the history keeps it. It never holds
// output or terminal input.
type Run struct {
	MachineID string            `json:"machine"`
	ActionID  string            `json:"action"`
	Params    map[string]string `json:"params,omitempty"`
	Start     time.Time         `json:"start"`
	Duration  time.Duration     `json:"duration"`
	// ExitCode is the command's exit code, or -1 when none arrived.
	ExitCode int `json:"exitCode"`
	// Fault says why a Run has no exit code, for example a lost connection.
	Fault string `json:"fault,omitempty"`
}

// Store holds the Machines and the history. Its methods are safe for
// concurrent use.
type Store interface {
	Machines() ([]Machine, error)
	Machine(id string) (Machine, error)
	// PutMachine adds the Machine, or replaces the one with the same id.
	PutMachine(m Machine) error
	DeleteMachine(id string) error

	// AddRun appends a Run to the history, which keeps the newest ones.
	AddRun(r Run) error
	// Runs returns the history of one Machine, the newest Run first.
	Runs(machineID string) ([]Run, error)
}
