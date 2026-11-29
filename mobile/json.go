package mobile

import (
	"bytes"
	"encoding/json"
	"fmt"
	"slices"

	"github.com/stevetosak/pult/action"
	"github.com/stevetosak/pult/core"
	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/core/store"
	"github.com/stevetosak/pult/fingerprint"
)

// The JSON values the Bridge returns. They are the Bridge's own contract with
// Kotlin, apart from the store's file format, so either can change alone.

type machineJSON struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Address string `json:"address"`
	User    string `json:"user"`
	// HostKey is the pinned key, absent until the Operator confirms one.
	HostKey *hostKeyJSON `json:"hostKey,omitempty"`
}

// hostKeyJSON is a host key as Kotlin shows it and passes it back to
// PinHostKey, unchanged.
type hostKeyJSON struct {
	Algorithm   string `json:"algorithm"`
	Fingerprint string `json:"fingerprint"`
	// Groups is the fingerprint's hash in the groups that pult host-key
	// prints too, for the Operator to compare.
	Groups []string `json:"groups"`
	Wire   []byte   `json:"wire"` // the SSH wire form, base64 in JSON
}

type machineActionJSON struct {
	// Action is the Action as the Machine lists it. Kotlin passes this object
	// back, unchanged, to ConfirmAction, Run and StartTerminalRun.
	Action action.Action `json:"action"`
	Pin    string        `json:"pin"`
	State  core.PinState `json:"state"` // confirmed, new or changed
	// Confirmed is the Action as the Operator confirmed it, for a changed
	// Action, so that the Pin dialog can show the change as a diff.
	Confirmed *action.Action `json:"confirmed,omitempty"`
}

type runJSON struct {
	ID         string            `json:"id"`
	ActionID   string            `json:"action"`
	Params     map[string]string `json:"params,omitempty"`
	Start      string            `json:"start"` // RFC 3339, UTC
	DurationMs int64             `json:"durationMs"`
	ExitCode   int               `json:"exitCode"` // -1 when none arrived
	Fault      string            `json:"fault,omitempty"`
	// Running is true while the Run goes on; its duration and exit code then
	// have no value yet.
	Running bool `json:"running,omitempty"`
}

// exitJSON is the result of a command that ended with an exit code.
type exitJSON struct {
	ExitCode int `json:"exitCode"`
}

func newHostKeyJSON(k remote.HostKey) *hostKeyJSON {
	fp := k.Fingerprint()
	return &hostKeyJSON{Algorithm: k.Algorithm, Fingerprint: fp, Groups: fingerprint.Groups(fp), Wire: k.Wire()}
}

func newMachineJSON(m store.Machine) (machineJSON, error) {
	out := machineJSON{ID: m.ID, Name: m.Name, Address: m.Address, User: m.User}
	if m.HostKey != nil {
		key, err := remote.ParseHostKey(m.HostKey.Algorithm, m.HostKey.Key)
		if err != nil {
			return machineJSON{}, fmt.Errorf("machine %s: %w", m.Name, err)
		}
		out.HostKey = newHostKeyJSON(key)
	}
	return out, nil
}

func newRunJSON(r store.Run) runJSON {
	return runJSON{
		ID:         r.ID,
		ActionID:   r.ActionID,
		Params:     r.Params,
		Start:      r.Start.UTC().Format("2006-01-02T15:04:05.000Z07:00"),
		DurationMs: r.Duration.Milliseconds(),
		ExitCode:   r.ExitCode,
		Fault:      r.Fault,
		Running:    r.Open,
	}
}

// decodeStrict decodes one JSON value and refuses fields it does not know, so
// a value Kotlin changed is refused and not read in part.
func decodeStrict(name, text string, v any) error {
	d := json.NewDecoder(bytes.NewReader([]byte(text)))
	d.DisallowUnknownFields()
	if err := d.Decode(v); err != nil {
		return invalidf("%s: %v", name, err)
	}
	if d.More() {
		return invalidf("%s: more than one JSON value", name)
	}
	return nil
}

func decodeAction(text string) (action.Action, error) {
	var a action.Action
	err := decodeStrict("action", text, &a)
	return a, err
}

// decodeValues reads the values of a Run; "" means none.
func decodeValues(text string) (map[string]string, error) {
	if text == "" {
		return nil, nil
	}
	var values map[string]string
	err := decodeStrict("values", text, &values)
	return values, err
}

// decodeHostKey reads a key Kotlin passes back and checks that its
// fingerprint and groups are the key's own.
func decodeHostKey(text string) (remote.HostKey, error) {
	var k hostKeyJSON
	if err := decodeStrict("host key", text, &k); err != nil {
		return remote.HostKey{}, err
	}
	key, err := remote.ParseHostKey(k.Algorithm, k.Wire)
	if err != nil {
		return remote.HostKey{}, invalidf("%v", err)
	}
	if key.Fingerprint() != k.Fingerprint {
		return remote.HostKey{}, invalidf("host key: fingerprint %s is not the key's own (%s)", k.Fingerprint, key.Fingerprint())
	}
	if !slices.Equal(k.Groups, fingerprint.Groups(k.Fingerprint)) {
		return remote.HostKey{}, invalidf("host key: groups %q are not the fingerprint's own", k.Groups)
	}
	return key, nil
}
