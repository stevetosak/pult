package remote_test

import (
	"bufio"
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"strings"
	"testing"
	"time"

	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/internal/sshtest"
	"golang.org/x/crypto/ssh"
)

// wait is how long a test waits for something that must happen.
const wait = 5 * time.Second

func config(s *sshtest.Server, pin *remote.HostKey) remote.Config {
	return remote.Config{
		Address:   s.Addr(),
		User:      "operator",
		Login:     remote.None{},
		Pin:       pin,
		Keepalive: 100 * time.Millisecond,
		Grace:     100 * time.Millisecond,
	}
}

func pinOf(t *testing.T, keys []ssh.Signer, keyType string) *remote.HostKey {
	t.Helper()
	key := sshtest.HostKey(keys, keyType)
	if key == nil {
		t.Fatalf("no %s key", keyType)
	}
	algorithm := keyType
	if keyType == ssh.KeyAlgoRSA {
		algorithm = ssh.KeyAlgoRSASHA256
	}
	return &remote.HostKey{Algorithm: algorithm, Key: key}
}

func connect(t *testing.T, s *sshtest.Server) *remote.Conn {
	t.Helper()
	pin := pinOf(t, sshtest.DefaultHostKeys(t), ssh.KeyAlgoED25519)
	conn, err := remote.Dial(context.Background(), config(s, pin))
	if err != nil {
		t.Fatalf("Dial: %v", err)
	}
	t.Cleanup(func() { conn.Close() })
	return conn
}

func receive[T any](t *testing.T, ch <-chan T, what string) T {
	t.Helper()
	select {
	case v := <-ch:
		return v
	case <-time.After(wait):
		t.Fatalf("no %s within %s", what, wait)
		panic("unreachable")
	}
}

func TestFirstConnectionReturnsTheKeyToConfirm(t *testing.T) {
	keys := sshtest.DefaultHostKeys(t)
	for _, tc := range []struct {
		name     string
		keyTypes []string
		want     string
	}{
		{"all three: Ed25519", []string{ssh.KeyAlgoED25519, ssh.KeyAlgoECDSA256, ssh.KeyAlgoRSA}, ssh.KeyAlgoED25519},
		{"no Ed25519: ECDSA", []string{ssh.KeyAlgoECDSA256, ssh.KeyAlgoRSA}, ssh.KeyAlgoECDSA256},
		{"only RSA: rsa-sha2-256", []string{ssh.KeyAlgoRSA}, ssh.KeyAlgoRSASHA256},
	} {
		t.Run(tc.name, func(t *testing.T) {
			var offered []ssh.Signer
			for _, k := range keys {
				for _, kt := range tc.keyTypes {
					if k.PublicKey().Type() == kt {
						offered = append(offered, k)
					}
				}
			}
			s := sshtest.Start(t, sshtest.Config{HostKeys: offered})

			_, err := remote.Dial(context.Background(), config(s, nil))
			var unpinned *remote.UnpinnedError
			if !errors.As(err, &unpinned) {
				t.Fatalf("Dial = %v, want *UnpinnedError", err)
			}
			if unpinned.Key.Algorithm != tc.want {
				t.Errorf("algorithm = %s, want %s", unpinned.Key.Algorithm, tc.want)
			}
			want := pinOf(t, keys, tc.keyTypes[0])
			if unpinned.Key.Fingerprint() != want.Fingerprint() {
				t.Errorf("fingerprint = %s, want %s", unpinned.Key.Fingerprint(), want.Fingerprint())
			}
			if s.Logins() != 0 {
				t.Errorf("Logins = %d: the login went on without a pin", s.Logins())
			}
		})
	}
}

func TestPinnedLoginOffersOnlyThePinnedAlgorithm(t *testing.T) {
	keys := sshtest.DefaultHostKeys(t)
	s := sshtest.Start(t, sshtest.Config{})
	// The server also has an Ed25519 key, which the first connection would
	// prefer; the ECDSA pin must still match.
	conn, err := remote.Dial(context.Background(), config(s, pinOf(t, keys, ssh.KeyAlgoECDSA256)))
	if err != nil {
		t.Fatalf("Dial with the ECDSA pin: %v", err)
	}
	conn.Close()
	if s.Logins() != 1 {
		t.Errorf("Logins = %d, want 1", s.Logins())
	}
}

func TestChangedHostKeyStopsTheLogin(t *testing.T) {
	pinned := pinOf(t, sshtest.DefaultHostKeys(t), ssh.KeyAlgoED25519)
	newKeys := sshtest.NewHostKeys(t)
	s := sshtest.Start(t, sshtest.Config{HostKeys: newKeys})

	_, err := remote.Dial(context.Background(), config(s, pinned))
	var mismatch *remote.HostKeyMismatchError
	if !errors.As(err, &mismatch) {
		t.Fatalf("Dial = %v, want *HostKeyMismatchError", err)
	}
	if mismatch.Pinned.Fingerprint() != pinned.Fingerprint() {
		t.Errorf("Pinned = %s", mismatch.Pinned)
	}
	if want := pinOf(t, newKeys, ssh.KeyAlgoED25519); mismatch.Shown.Fingerprint() != want.Fingerprint() {
		t.Errorf("Shown = %s, want %s", mismatch.Shown, want)
	}
	if s.Logins() != 0 {
		t.Errorf("Logins = %d: the login went on with a changed key", s.Logins())
	}
}

func TestHeldLoginShowsTheBannerAndWaits(t *testing.T) {
	hold := make(chan struct{})
	s := sshtest.Start(t, sshtest.Config{Banner: "check at https://example.com/a\n", Hold: hold})
	banners := make(chan string, 1)
	cfg := config(s, pinOf(t, sshtest.DefaultHostKeys(t), ssh.KeyAlgoED25519))
	cfg.Banner = func(text string) { banners <- text }
	dialed := make(chan error, 1)
	go func() {
		conn, err := remote.Dial(context.Background(), cfg)
		if err == nil {
			conn.Close()
		}
		dialed <- err
	}()

	if banner := receive(t, banners, "banner"); banner != "check at https://example.com/a\n" {
		t.Errorf("banner = %q", banner)
	}
	// Longer than a keepalive interval: the login itself has no time limit.
	select {
	case err := <-dialed:
		t.Fatalf("the login ended while held: %v", err)
	case <-time.After(300 * time.Millisecond):
	}
	close(hold)
	if err := receive(t, dialed, "login"); err != nil {
		t.Fatalf("login after the check: %v", err)
	}
}

func TestCancelEndsAHeldLogin(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{Banner: "check\n", Hold: make(chan struct{})})
	ctx, cancel := context.WithCancel(context.Background())
	cfg := config(s, pinOf(t, sshtest.DefaultHostKeys(t), ssh.KeyAlgoED25519))
	cfg.Banner = func(string) { cancel() }

	dialed := make(chan error, 1)
	go func() {
		_, err := remote.Dial(ctx, cfg)
		dialed <- err
	}()
	if err := receive(t, dialed, "end of the login"); !errors.Is(err, context.Canceled) {
		t.Fatalf("Dial = %v, want context.Canceled", err)
	}
}

func TestCommandStreamsItsOutput(t *testing.T) {
	release := make(chan struct{})
	s := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit {
		fmt.Fprintf(s.Stdout, "first %s\n", s.Command)
		fmt.Fprintln(s.Stderr, "a warning")
		<-release
		fmt.Fprintln(s.Stdout, "second")
		return sshtest.Exit{Code: 3}
	}})
	conn := connect(t, s)
	stdoutR, stdoutW := io.Pipe()
	var stderr bytes.Buffer
	type result struct {
		code int
		err  error
	}
	ran := make(chan result, 1)
	go func() {
		code, err := conn.Command(context.Background(), "keep-awake", stdoutW, &stderr)
		stdoutW.Close()
		ran <- result{code, err}
	}()

	lines := bufio.NewReader(stdoutR)
	if line, _ := lines.ReadString('\n'); line != "first keep-awake\n" {
		t.Errorf("first line = %q", line)
	}
	close(release) // the first line arrived while the command still ran
	if rest, _ := io.ReadAll(lines); string(rest) != "second\n" {
		t.Errorf("rest = %q", rest)
	}
	r := receive(t, ran, "end of the command")
	if r.code != 3 || r.err != nil {
		t.Errorf("Command = %d, %v; want 3, nil", r.code, r.err)
	}
	if stderr.String() != "a warning\n" {
		t.Errorf("stderr = %q", stderr.String())
	}
}

func TestCommandExitCodes(t *testing.T) {
	for _, tc := range []struct {
		name string
		exit sshtest.Exit
		want int
	}{
		{"success", sshtest.Exit{Code: 0}, 0},
		{"failure", sshtest.Exit{Code: 125}, 125},
		{"killed", sshtest.Exit{Signal: "KILL"}, 128 + 9},
	} {
		t.Run(tc.name, func(t *testing.T) {
			s := sshtest.Start(t, sshtest.Config{Handler: func(*sshtest.Session) sshtest.Exit { return tc.exit }})
			code, err := connect(t, s).Command(context.Background(), "x", io.Discard, io.Discard)
			if code != tc.want || err != nil {
				t.Errorf("Command = %d, %v; want %d, nil", code, err, tc.want)
			}
		})
	}
}

func TestCancelSendsSIGTERM(t *testing.T) {
	signals := make(chan string, 1)
	s := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit {
		sig := <-s.Signals
		signals <- sig
		return sshtest.Exit{Signal: sig}
	}})
	ctx, cancel := context.WithCancel(context.Background())
	cancel()

	code, err := connect(t, s).Command(ctx, "keep-awake", io.Discard, io.Discard)
	if !errors.Is(err, context.Canceled) || code != 128+15 {
		t.Errorf("Command = %d, %v; want 143, context.Canceled", code, err)
	}
	if sig := receive(t, signals, "signal"); sig != "TERM" {
		t.Errorf("signal = %s, want TERM", sig)
	}
}

func TestCancelClosesAfterTheGracePeriod(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit {
		<-s.Done // ignores SIGTERM
		return sshtest.Exit{}
	}})
	conn := connect(t, s)
	ctx, cancel := context.WithCancel(context.Background())
	cancel()

	code, err := conn.Command(ctx, "stubborn", io.Discard, io.Discard)
	if !errors.Is(err, context.Canceled) || code != remote.NoExit {
		t.Errorf("Command = %d, %v; want NoExit, context.Canceled", code, err)
	}
	if conn.Err() != nil {
		t.Errorf("the connection ended with the session: %v", conn.Err())
	}
}

func TestTerminal(t *testing.T) {
	type seen struct {
		pty     sshtest.PTY
		command string
		resize  sshtest.Size
	}
	seenCh := make(chan seen, 1)
	s := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit {
		line, _ := bufio.NewReader(s.Stdin).ReadString('\n')
		fmt.Fprintf(s.Stdout, "typed %s", line)
		seenCh <- seen{*s.PTY, s.Command, <-s.Resizes}
		return sshtest.Exit{Code: 0}
	}})
	var output bytes.Buffer
	term, err := connect(t, s).Terminal("", remote.Size{Rows: 40, Cols: 100}, &output)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := term.Write([]byte("unlock\n")); err != nil {
		t.Fatal(err)
	}
	if err := term.Resize(remote.Size{Rows: 50, Cols: 120}); err != nil {
		t.Fatal(err)
	}
	if code, err := term.Wait(); code != 0 || err != nil {
		t.Errorf("Wait = %d, %v; want 0, nil", code, err)
	}

	got := receive(t, seenCh, "terminal")
	if got.command != "" {
		t.Errorf("command = %q, want a shell", got.command)
	}
	if got.pty.Term != "xterm-256color" || got.pty.Size != (sshtest.Size{Rows: 40, Cols: 100}) || got.pty.Modes[ssh.ECHO] != 1 {
		t.Errorf("pty = %+v", got.pty)
	}
	if got.resize != (sshtest.Size{Rows: 50, Cols: 120}) {
		t.Errorf("resize = %+v", got.resize)
	}
	if output.String() != "typed unlock\n" {
		t.Errorf("output = %q", output.String())
	}
}

func TestTerminalCloseHangsUp(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit {
		<-s.Done
		return sshtest.Exit{}
	}})
	term, err := connect(t, s).Terminal("vault-unlock", remote.Size{Rows: 24, Cols: 80}, io.Discard)
	if err != nil {
		t.Fatal(err)
	}
	term.Close()
	waited := make(chan struct{})
	go func() {
		term.Wait()
		close(waited)
	}()
	receive(t, waited, "end of the terminal")
}

func TestDroppedConnectionIsLost(t *testing.T) {
	started := make(chan struct{})
	s := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit {
		close(started)
		<-s.Done
		return sshtest.Exit{}
	}})
	conn := connect(t, s)
	ran := make(chan error, 1)
	go func() {
		_, err := conn.Command(context.Background(), "keep-awake", io.Discard, io.Discard)
		ran <- err
	}()
	receive(t, started, "start of the command")

	s.Drop()
	if err := receive(t, ran, "end of the command"); !errors.Is(err, remote.ErrConnectionLost) {
		t.Errorf("Command = %v, want ErrConnectionLost", err)
	}
	receive(t, conn.Done(), "end of the connection")
	if !errors.Is(conn.Err(), remote.ErrConnectionLost) {
		t.Errorf("Err = %v, want ErrConnectionLost", conn.Err())
	}
}

func TestSilentTunnelIsLostByKeepalive(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{})
	conn := connect(t, s)

	s.Blackhole()
	receive(t, conn.Done(), "end of the connection")
	if err := conn.Err(); !errors.Is(err, remote.ErrConnectionLost) || !strings.Contains(err.Error(), "keepalive") {
		t.Errorf("Err = %v, want ErrConnectionLost by keepalive", err)
	}
	if _, err := conn.Command(context.Background(), "x", io.Discard, io.Discard); !errors.Is(err, remote.ErrConnectionLost) {
		t.Errorf("Command after the loss = %v, want ErrConnectionLost", err)
	}
}

func TestClose(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{})
	conn := connect(t, s)
	if conn.Err() != nil {
		t.Fatalf("Err while open = %v", conn.Err())
	}
	conn.Close()
	receive(t, conn.Done(), "end of the connection")
	if !errors.Is(conn.Err(), remote.ErrClosed) {
		t.Errorf("Err = %v, want ErrClosed", conn.Err())
	}
}

func TestParseHostKey(t *testing.T) {
	keys := sshtest.DefaultHostKeys(t)
	for _, keyType := range []string{ssh.KeyAlgoED25519, ssh.KeyAlgoECDSA256, ssh.KeyAlgoRSA} {
		pin := pinOf(t, keys, keyType)
		got, err := remote.ParseHostKey(pin.Algorithm, pin.Wire())
		if err != nil || got.Fingerprint() != pin.Fingerprint() || got.Algorithm != pin.Algorithm {
			t.Errorf("%s: ParseHostKey = %v, %v", keyType, got, err)
		}
	}
	ed := pinOf(t, keys, ssh.KeyAlgoED25519)
	if _, err := remote.ParseHostKey(ssh.KeyAlgoECDSA256, ed.Wire()); err == nil {
		t.Error("an Ed25519 key stored for ECDSA was read")
	}
	if _, err := remote.ParseHostKey(ssh.KeyAlgoRSA, pinOf(t, keys, ssh.KeyAlgoRSA).Wire()); err == nil {
		t.Error("the algorithm ssh-rsa (SHA-1) was read")
	}
}

func TestRefusedLoginIsLoginRefused(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{Refuse: true})
	pin := pinOf(t, sshtest.DefaultHostKeys(t), ssh.KeyAlgoED25519)

	_, err := remote.Dial(context.Background(), config(s, pin))
	if !errors.Is(err, remote.ErrLoginRefused) {
		t.Fatalf("Dial = %v, want ErrLoginRefused", err)
	}
	if !strings.HasPrefix(err.Error(), "login: ") {
		t.Errorf("text = %q, want the text of the login error", err)
	}
}

func TestClosedPortIsRefused(t *testing.T) {
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	addr := l.Addr().String()
	l.Close()

	_, err = remote.Dial(context.Background(), remote.Config{Address: addr, User: "operator", Login: remote.None{}})
	if !errors.Is(err, remote.ErrRefused) {
		t.Fatalf("Dial = %v, want ErrRefused", err)
	}
}
