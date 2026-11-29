// Package sshtest is an SSH server for the tests of the Core and the Bridge. It
// does on purpose what a Machine's server does in the field: it sends a banner,
// holds a login as a Tailscale SSH rule in check mode does, runs commands and
// terminals with window changes and signals, and loses its connections through
// a proxy in front of it.
package sshtest

import (
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/rsa"
	"errors"
	"net"
	"sync"
	"sync/atomic"
	"testing"

	"golang.org/x/crypto/ssh"
)

// Config is what a Server does.
type Config struct {
	// HostKeys are the server's host keys; nil means DefaultHostKeys.
	HostKeys []ssh.Signer
	// Banner is sent once in each login, before the login is accepted.
	Banner string
	// Hold, when set, keeps each login waiting after the banner until Hold is
	// closed.
	Hold <-chan struct{}
	// Refuse refuses each login after the host key, as a Tailscale SSH rule
	// that does not let the user in.
	Refuse bool
	// Handler runs each command and shell; nil refuses them.
	Handler Handler
}

// Server is an SSH server that accepts the "none" login, behind a proxy that
// can lose its connections. Clients dial Addr.
type Server struct {
	handler  Handler
	config   *ssh.ServerConfig
	listener net.Listener
	proxy    *proxy
	closed   chan struct{}
	logins   atomic.Int64
	wg       sync.WaitGroup
	once     sync.Once
}

var (
	// errServerClosed ends a held login when the Server closes.
	errServerClosed = errors.New("server closed")
	errRefused      = errors.New("login refused by the test server")
)

// Start starts a Server on the loopback interface; it closes when the test
// ends.
func Start(t testing.TB, cfg Config) *Server {
	t.Helper()
	keys := cfg.HostKeys
	if keys == nil {
		keys = DefaultHostKeys(t)
	}
	s := &Server{handler: cfg.Handler, closed: make(chan struct{})}
	s.config = &ssh.ServerConfig{
		NoClientAuth:         true,
		NoClientAuthCallback: s.holdLogin(cfg.Hold, cfg.Refuse),
	}
	if cfg.Banner != "" {
		s.config.BannerCallback = func(ssh.ConnMetadata) string { return cfg.Banner }
	}
	for _, key := range keys {
		s.config.AddHostKey(key)
	}

	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("sshtest: %v", err)
	}
	s.listener = listener
	s.proxy, err = startProxy(listener.Addr().String())
	if err != nil {
		listener.Close()
		t.Fatalf("sshtest: %v", err)
	}
	s.wg.Go(s.accept)
	t.Cleanup(s.Close)
	return s
}

// Addr is the address clients dial: the proxy in front of the server.
func (s *Server) Addr() string {
	return s.proxy.addr()
}

// Logins counts the logins the server accepted.
func (s *Server) Logins() int {
	return int(s.logins.Load())
}

// Blackhole makes every open connection stop carrying bytes, in both
// directions, while it stays open: a tunnel that went away under it. New
// connections are not affected.
func (s *Server) Blackhole() {
	s.proxy.blackhole()
}

// Drop closes every open connection. New connections are not affected.
func (s *Server) Drop() {
	s.proxy.drop()
}

// Close stops the server, closes its connections and ends held logins.
func (s *Server) Close() {
	s.once.Do(func() {
		close(s.closed)
		s.proxy.close()
		s.listener.Close()
		s.wg.Wait()
	})
}

func (s *Server) holdLogin(hold <-chan struct{}, refuse bool) func(ssh.ConnMetadata) (*ssh.Permissions, error) {
	// A login counts here, before the server sends its success: a client's
	// Dial returns only after that, so a test sees the count at once.
	return func(ssh.ConnMetadata) (*ssh.Permissions, error) {
		if hold != nil {
			select {
			case <-hold:
			case <-s.closed:
				return nil, errServerClosed
			}
		}
		if refuse {
			return nil, errRefused
		}
		s.logins.Add(1)
		return nil, nil
	}
}

func (s *Server) accept() {
	for {
		conn, err := s.listener.Accept()
		if err != nil {
			return
		}
		s.wg.Go(func() { s.serve(conn) })
	}
}

func (s *Server) serve(conn net.Conn) {
	sconn, channels, requests, err := ssh.NewServerConn(conn, s.config)
	if err != nil {
		conn.Close()
		return
	}
	defer sconn.Close()
	go ssh.DiscardRequests(requests) // answers keepalives
	for nc := range channels {
		if nc.ChannelType() != "session" {
			nc.Reject(ssh.UnknownChannelType, "only session channels")
			continue
		}
		ch, chRequests, err := nc.Accept()
		if err != nil {
			continue
		}
		go serveSession(s.handler, sconn.User(), ch, chRequests)
	}
}

var defaultHostKeys = sync.OnceValues(newHostKeys)

// DefaultHostKeys returns the host keys a Server has when its Config names
// none: one Ed25519, one ECDSA P-256 and one RSA key, the three that Tailscale
// SSH offers. They are made once for each test binary.
func DefaultHostKeys(t testing.TB) []ssh.Signer {
	t.Helper()
	keys, err := defaultHostKeys()
	if err != nil {
		t.Fatalf("sshtest: host keys: %v", err)
	}
	return keys
}

// NewHostKeys returns a new set of the three host keys, for a Machine whose
// key changed.
func NewHostKeys(t testing.TB) []ssh.Signer {
	t.Helper()
	keys, err := newHostKeys()
	if err != nil {
		t.Fatalf("sshtest: host keys: %v", err)
	}
	return keys
}

func newHostKeys() ([]ssh.Signer, error) {
	_, edKey, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		return nil, err
	}
	ecKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return nil, err
	}
	rsaKey, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		return nil, err
	}
	var signers []ssh.Signer
	for _, key := range []any{edKey, ecKey, rsaKey} {
		signer, err := ssh.NewSignerFromKey(key)
		if err != nil {
			return nil, err
		}
		signers = append(signers, signer)
	}
	return signers, nil
}

// HostKey returns the public key of the given type (for example
// ssh.KeyAlgoED25519) from keys, or nil.
func HostKey(keys []ssh.Signer, keyType string) ssh.PublicKey {
	for _, key := range keys {
		if key.PublicKey().Type() == keyType {
			return key.PublicKey()
		}
	}
	return nil
}
