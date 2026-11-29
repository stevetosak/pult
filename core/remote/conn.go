// Package remote is the Core's SSH side: the login, the host key pin, one kept
// connection to a Machine, and the commands and terminals on it.
package remote

import (
	"context"
	"errors"
	"fmt"
	"net"
	"sync"
	"time"

	"golang.org/x/crypto/ssh"
)

const (
	// DefaultKeepalive is how often a connection asks the Machine for a
	// reply; a connection with no reply within one interval is lost.
	DefaultKeepalive = 15 * time.Second
	// DefaultGrace is how long a cancelled command has after SIGTERM before
	// its session closes.
	DefaultGrace = 5 * time.Second

	keepaliveRequest = "keepalive@openssh.com"
)

var (
	// ErrConnectionLost is the error of a connection that ended without
	// Close: the Machine or the tunnel went away.
	ErrConnectionLost = errors.New("connection lost")
	// ErrClosed is the error of a connection after Close.
	ErrClosed = errors.New("connection closed")

	errUnpinned = errors.New("host key not pinned")
	errMismatch = errors.New("host key mismatch")
)

// Config is how to reach and log in to a Machine.
type Config struct {
	Address string // host:port
	User    string
	Login   Login
	// Pin is the confirmed host key; nil stops the login after the handshake
	// with an *UnpinnedError.
	Pin *HostKey
	// Banner receives each banner as it arrives, for example the URL of a
	// Tailscale SSH check. It may be nil.
	Banner func(text string)
	// Keepalive and Grace are DefaultKeepalive and DefaultGrace when zero.
	Keepalive time.Duration
	Grace     time.Duration
}

// Conn is a kept connection to a Machine. Commands and terminals run as
// sessions on it. Its methods are safe for concurrent use.
type Conn struct {
	client *ssh.Client
	grace  time.Duration

	done chan struct{}
	once sync.Once
	err  error // set before done is closed
}

// Dial connects and logs in. The login has no time limit of its own, because
// a Tailscale SSH check waits for the Operator; it ends when ctx ends. A failed
// connect is of a kind in faults.go when Dial knows its cause.
func Dial(ctx context.Context, cfg Config) (*Conn, error) {
	var shown ssh.PublicKey
	var verdict error
	clientConfig := &ssh.ClientConfig{
		User:              cfg.User,
		Auth:              cfg.Login.AuthMethods(),
		HostKeyAlgorithms: hostKeyAlgorithms,
		HostKeyCallback: func(_ string, _ net.Addr, key ssh.PublicKey) error {
			shown = key
			switch {
			case cfg.Pin == nil:
				verdict = errUnpinned
			case !sameKey(key, cfg.Pin.Key):
				verdict = errMismatch
			}
			return verdict
		},
	}
	if cfg.Pin != nil {
		clientConfig.HostKeyAlgorithms = []string{cfg.Pin.Algorithm}
	}
	if cfg.Banner != nil {
		clientConfig.BannerCallback = func(text string) error {
			cfg.Banner(text)
			return nil
		}
	}

	var dialer net.Dialer
	raw, err := dialer.DialContext(ctx, "tcp", cfg.Address)
	if err != nil {
		return nil, dialFault(err)
	}
	stop := context.AfterFunc(ctx, func() { raw.Close() })
	sshConn, channels, requests, err := ssh.NewClientConn(raw, cfg.Address, clientConfig)
	if !stop() {
		if err == nil {
			sshConn.Close()
		}
		raw.Close()
		return nil, ctx.Err()
	}
	if err != nil {
		raw.Close()
		return nil, loginError(err, verdict, shown, cfg.Pin)
	}

	c := &Conn{
		client: ssh.NewClient(sshConn, channels, requests),
		grace:  orDefault(cfg.Grace, DefaultGrace),
		done:   make(chan struct{}),
	}
	go c.watch()
	go c.keepalive(orDefault(cfg.Keepalive, DefaultKeepalive))
	return c, nil
}

func loginError(err, verdict error, shown ssh.PublicKey, pin *HostKey) error {
	switch verdict {
	case errUnpinned:
		return &UnpinnedError{Key: HostKey{Algorithm: algorithmFor(shown), Key: shown}}
	case errMismatch:
		return &HostKeyMismatchError{Pinned: *pin, Shown: HostKey{Algorithm: algorithmFor(shown), Key: shown}}
	}
	// The callback ran and passed when it saw a key and gave no verdict.
	return handshakeFault(fmt.Errorf("login: %w", err), shown != nil)
}

func orDefault(d, def time.Duration) time.Duration {
	if d <= 0 {
		return def
	}
	return d
}

// Done is closed when the connection has ended; Err then says why.
func (c *Conn) Done() <-chan struct{} {
	return c.done
}

// Err is nil while the connection is open. After it ends, Err is ErrClosed
// after Close, or wraps ErrConnectionLost and its cause.
func (c *Conn) Err() error {
	select {
	case <-c.done:
		return c.err
	default:
		return nil
	}
}

// Close ends the connection and every session on it.
func (c *Conn) Close() error {
	c.end(ErrClosed)
	return nil
}

// end records why the connection ended, the first time only, and closes it.
func (c *Conn) end(err error) {
	c.once.Do(func() {
		c.err = err
		c.client.Close()
		close(c.done)
	})
}

func (c *Conn) lose(cause error) {
	c.end(fmt.Errorf("%w: %w", ErrConnectionLost, cause))
}

// watch ends the connection when the Machine or the network closes it.
func (c *Conn) watch() {
	err := c.client.Wait()
	if err == nil {
		err = errors.New("closed by the Machine")
	}
	c.lose(err)
}

// keepalive asks the Machine for a reply each interval. A silent tunnel never
// closes the socket, so a missing reply is how a lost one is found.
func (c *Conn) keepalive(interval time.Duration) {
	ticker := time.NewTicker(interval)
	defer ticker.Stop()
	for {
		select {
		case <-c.done:
			return
		case <-ticker.C:
		}
		replied := make(chan error, 1)
		go func() {
			_, _, err := c.client.SendRequest(keepaliveRequest, true, nil)
			replied <- err
		}()
		select {
		case <-c.done:
			return
		case err := <-replied:
			if err != nil {
				c.lose(err)
				return
			}
		case <-time.After(interval):
			c.lose(fmt.Errorf("no keepalive reply within %s", interval))
			return
		}
	}
}

// lost reports whether the connection is gone, and ends it if so. When the
// connection is not known to be gone yet, it asks the Machine: an ending
// connection closes its sessions before its own end is seen.
func (c *Conn) lost() bool {
	select {
	case <-c.done:
		return true
	default:
	}
	if _, _, err := c.client.SendRequest(keepaliveRequest, true, nil); err != nil {
		c.lose(err)
		return true
	}
	return false
}
