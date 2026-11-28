// Package core is the Go Core of the Pult app, which the Android app binds
// with gomobile through the Bridge (ADR 0001). It keeps the Machines and their
// pins, holds one SSH connection for each Machine, lists and runs Actions, and
// keeps the history of the Runs.
package core

import (
	"context"
	"fmt"
	"sync"
	"time"

	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/core/store"
)

// version is set at link time by `make bind` (-ldflags -X).
var version = "dev"

// Version returns the version of the Core the app was built with.
func Version() string {
	return version
}

// Events receives what a Machine says outside a Run.
type Events interface {
	// Banner is a banner the Machine sent during a login, for example the URL
	// of a Tailscale SSH check, which the Operator opens to approve the login.
	Banner(machineID, text string)
}

// Config is how to open the Core.
type Config struct {
	// Dir is the app's private directory, where the store keeps its files.
	Dir    string
	Events Events // may be nil
	// Keepalive and Grace are remote.DefaultKeepalive and remote.DefaultGrace
	// when zero.
	Keepalive time.Duration
	Grace     time.Duration
}

// Core is the app's logic. Its methods are safe for concurrent use.
type Core struct {
	store     store.Store
	events    Events
	keepalive time.Duration
	grace     time.Duration

	edit sync.Mutex // serialises read-modify-write of a Machine

	mu    sync.Mutex
	conns map[string]*remote.Conn // by Machine id
}

// Open opens the Core on the store in cfg.Dir.
func Open(cfg Config) (*Core, error) {
	files, err := store.OpenFiles(cfg.Dir)
	if err != nil {
		return nil, err
	}
	// No Run of an earlier process can still go on: the process that ran it
	// has ended, and its connection with it.
	if _, err := files.CloseOpenRuns(FaultEndedWithApp); err != nil {
		return nil, err
	}
	return &Core{
		store:     files,
		events:    cfg.Events,
		keepalive: cfg.Keepalive,
		grace:     cfg.Grace,
		conns:     map[string]*remote.Conn{},
	}, nil
}

// Close closes every connection.
func (c *Core) Close() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	for id, conn := range c.conns {
		conn.Close()
		delete(c.conns, id)
	}
	return nil
}

// conn returns the Machine's kept connection, or connects when it has none or
// its connection was lost. The login can wait for a Tailscale SSH check, so no
// lock is held while it runs.
func (c *Core) conn(ctx context.Context, id string) (*remote.Conn, error) {
	if conn := c.openConn(id); conn != nil {
		return conn, nil
	}
	m, err := c.store.Machine(id)
	if err != nil {
		return nil, err
	}
	cfg, err := c.dialConfig(m)
	if err != nil {
		return nil, err
	}
	conn, err := remote.Dial(ctx, cfg)
	if err != nil {
		return nil, err
	}

	c.mu.Lock()
	defer c.mu.Unlock()
	if kept := c.conns[id]; kept != nil && kept.Err() == nil {
		conn.Close() // another call connected first
		return kept, nil
	}
	c.conns[id] = conn
	return conn, nil
}

// openConn returns the kept connection while it is open; a lost one is
// dropped, so that the next use connects again.
func (c *Core) openConn(id string) *remote.Conn {
	c.mu.Lock()
	defer c.mu.Unlock()
	conn := c.conns[id]
	if conn != nil && conn.Err() != nil {
		delete(c.conns, id)
		return nil
	}
	return conn
}

func (c *Core) closeConn(id string) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if conn := c.conns[id]; conn != nil {
		conn.Close()
		delete(c.conns, id)
	}
}

func (c *Core) dialConfig(m store.Machine) (remote.Config, error) {
	login, err := loginFor(m.Login)
	if err != nil {
		return remote.Config{}, err
	}
	cfg := remote.Config{
		Address:   m.Address,
		User:      m.User,
		Login:     login,
		Keepalive: c.keepalive,
		Grace:     c.grace,
	}
	if m.HostKey != nil {
		pin, err := remote.ParseHostKey(m.HostKey.Algorithm, m.HostKey.Key)
		if err != nil {
			return remote.Config{}, fmt.Errorf("machine %s: %w", m.Name, err)
		}
		cfg.Pin = &pin
	}
	if c.events != nil {
		cfg.Banner = func(text string) { c.events.Banner(m.ID, text) }
	}
	return cfg, nil
}

// LoginNone is the login with no key, through Tailscale SSH.
const LoginNone = "none"

// loginFor returns the login method a Machine names.
func loginFor(name string) (remote.Login, error) {
	switch name {
	case LoginNone:
		return remote.None{}, nil
	}
	return nil, fmt.Errorf("unknown login method %q", name)
}
