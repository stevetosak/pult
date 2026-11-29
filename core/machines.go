package core

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"net"
	"strings"

	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/core/store"
)

// defaultPort is the SSH port an address without one gets.
const defaultPort = "22"

// AddMachine adds a Machine that logs in with no key. The address is a name
// or an IP address, with a port or without one (22). The Machine has no host
// key pin until the Operator confirms one: see Connect and PinHostKey.
func (c *Core) AddMachine(name, address, user string) (store.Machine, error) {
	f, err := checkFields(name, address, user)
	if err != nil {
		return store.Machine{}, err
	}
	m := store.Machine{ID: newID(), Login: LoginNone}
	f.apply(&m)
	if err := c.store.PutMachine(m); err != nil {
		return store.Machine{}, err
	}
	return m, nil
}

// EditMachine changes a Machine's name, address and user, checked as
// AddMachine checks them. The host key pin and the Action pins stay: at
// another address, the pinned key stops a system that is not the Machine
// (ADR 0007). A changed address or user closes the connection, so the next
// use connects with the new values.
func (c *Core) EditMachine(id, name, address, user string) (store.Machine, error) {
	f, err := checkFields(name, address, user)
	if err != nil {
		return store.Machine{}, err
	}
	var moved bool
	m, err := c.changeMachine(id, func(m *store.Machine) {
		moved = m.Address != f.address || m.User != f.user
		f.apply(m)
	})
	if err != nil {
		return store.Machine{}, err
	}
	if moved {
		c.closeConn(id)
	}
	return m, nil
}

// fields are the values of a Machine that the Operator types.
type fields struct{ name, address, user string }

// checkFields trims the values and gives the address its port; a missing
// value is an invalid input.
func checkFields(name, address, user string) (fields, error) {
	name, user = strings.TrimSpace(name), strings.TrimSpace(user)
	if name == "" || user == "" {
		return fields{}, invalid(errors.New("a Machine needs a name and a user"))
	}
	address, err := withPort(address)
	if err != nil {
		return fields{}, invalid(err)
	}
	return fields{name, address, user}, nil
}

func (f fields) apply(m *store.Machine) {
	m.Name, m.Address, m.User = f.name, f.address, f.user
}

// withPort returns host:port, with port 22 when the address has none.
func withPort(address string) (string, error) {
	address = strings.TrimSpace(address)
	if host, port, err := net.SplitHostPort(address); err == nil {
		if host == "" || port == "" {
			return "", errors.New("the address needs a host and a port")
		}
		return address, nil
	}
	host := strings.TrimSuffix(strings.TrimPrefix(address, "["), "]")
	if host == "" {
		return "", errors.New("the address needs a host")
	}
	return net.JoinHostPort(host, defaultPort), nil
}

func newID() string {
	b := make([]byte, 8)
	rand.Read(b) // never fails (crypto/rand)
	return hex.EncodeToString(b)
}

// Machines returns the Machines in the order they were added.
func (c *Core) Machines() ([]store.Machine, error) {
	return c.store.Machines()
}

// RemoveMachine closes the Machine's connection and forgets the Machine and
// its pins. Its history stays until newer Runs replace it.
func (c *Core) RemoveMachine(id string) error {
	c.closeConn(id)
	c.edit.Lock()
	defer c.edit.Unlock()
	return c.store.DeleteMachine(id)
}

// Connect connects to the Machine, or does nothing when it is connected. A
// Machine without a host key pin returns an *remote.UnpinnedError with the
// key it showed, for the Operator to confirm with PinHostKey; a changed key
// returns an *remote.HostKeyMismatchError.
func (c *Core) Connect(ctx context.Context, id string) error {
	_, err := c.conn(ctx, id)
	return err
}

// PinHostKey stores the host key the Operator confirmed. A connection that
// is open closes, so the next one shows the pinned key.
func (c *Core) PinHostKey(id string, key remote.HostKey) error {
	c.closeConn(id)
	return c.updateMachine(id, func(m *store.Machine) {
		m.HostKey = &store.HostKeyPin{Algorithm: key.Algorithm, Key: key.Wire()}
	})
}

func (c *Core) updateMachine(id string, change func(*store.Machine)) error {
	_, err := c.changeMachine(id, change)
	return err
}

// changeMachine changes the stored Machine under the edit lock and returns
// it as stored.
func (c *Core) changeMachine(id string, change func(*store.Machine)) (store.Machine, error) {
	c.edit.Lock()
	defer c.edit.Unlock()
	m, err := c.store.Machine(id)
	if err != nil {
		return store.Machine{}, err
	}
	change(&m)
	if err := c.store.PutMachine(m); err != nil {
		return store.Machine{}, err
	}
	return m, nil
}
