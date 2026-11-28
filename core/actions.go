package core

import (
	"bytes"
	"context"
	"fmt"
	"strings"

	"github.com/stevetosak/pult/action"
	"github.com/stevetosak/pult/core/store"
)

// listCommand prints the Machine's Listing (ADR 0002).
const listCommand = "pult list --json"

// PinState tells whether the Operator confirmed an Action as the Machine
// shows it now.
type PinState string

const (
	// PinConfirmed: the Operator confirmed this Action as it is.
	PinConfirmed PinState = "confirmed"
	// PinNew: the Operator never confirmed an Action with this id.
	PinNew PinState = "new"
	// PinChanged: the Action changed since the Operator confirmed it.
	PinChanged PinState = "changed"
)

// MachineAction is an Action as a Machine lists it, with its pin and whether
// the Operator confirmed that pin.
type MachineAction struct {
	Action action.Action
	Pin    string
	State  PinState
	// Confirmed is the Action as the Operator confirmed it, for a changed
	// Action; nil otherwise.
	Confirmed *action.Action
}

// Actions reads the Machine's Listing through `pult list --json`, in the
// order of its Action file.
func (c *Core) Actions(ctx context.Context, id string) ([]MachineAction, error) {
	conn, err := c.conn(ctx, id)
	if err != nil {
		return nil, err
	}
	var stdout, stderr bytes.Buffer
	code, err := conn.Command(ctx, listCommand, &stdout, &stderr)
	if err != nil {
		return nil, err
	}
	if code != 0 {
		return nil, fmt.Errorf("%s exited with %d: %s", listCommand, code, strings.TrimSpace(stderr.String()))
	}
	listing, err := action.DecodeListing(stdout.Bytes())
	if err != nil {
		return nil, err
	}
	m, err := c.store.Machine(id)
	if err != nil {
		return nil, err
	}
	actions := make([]MachineAction, len(listing.Actions))
	for i, a := range listing.Actions {
		pin := action.Pin(a)
		actions[i] = MachineAction{Action: a, Pin: pin, State: pinState(m.ActionPins, a.ID, pin)}
		if actions[i].State == PinChanged {
			confirmed := m.ActionPins[a.ID].Action
			actions[i].Confirmed = &confirmed
		}
	}
	return actions, nil
}

func pinState(confirmed map[string]store.ActionPin, id, pin string) PinState {
	switch old, ok := confirmed[id]; {
	case !ok:
		return PinNew
	case old.Pin != pin:
		return PinChanged
	}
	return PinConfirmed
}

// ConfirmAction stores the pin of the Action as the Operator saw it.
func (c *Core) ConfirmAction(id string, a action.Action) error {
	if err := action.Validate(a); err != nil {
		return invalid(err)
	}
	return c.updateMachine(id, func(m *store.Machine) {
		if m.ActionPins == nil {
			m.ActionPins = map[string]store.ActionPin{}
		}
		m.ActionPins[a.ID] = store.ActionPin{Pin: action.Pin(a), Action: a}
	})
}
