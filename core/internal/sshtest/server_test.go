package sshtest_test

import (
	"bufio"
	"bytes"
	"errors"
	"fmt"
	"io"
	"testing"
	"time"

	"github.com/stevetosak/pult/core/internal/sshtest"
	"golang.org/x/crypto/ssh"
)

// wait is how long a test waits for something that must happen.
const wait = 5 * time.Second

func clientConfig(banners chan<- string) *ssh.ClientConfig {
	return &ssh.ClientConfig{
		User:            "operator",
		HostKeyCallback: ssh.InsecureIgnoreHostKey(),
		BannerCallback: func(message string) error {
			if banners != nil {
				banners <- message
			}
			return nil
		},
		Timeout: wait,
	}
}

func dial(t *testing.T, s *sshtest.Server) *ssh.Client {
	t.Helper()
	client, err := ssh.Dial("tcp", s.Addr(), clientConfig(nil))
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	t.Cleanup(func() { client.Close() })
	return client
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

func TestCommandStreamsAndExitStatus(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit {
		fmt.Fprintf(s.Stdout, "%s ran %q\n", s.User, s.Command)
		fmt.Fprintln(s.Stderr, "a warning")
		return sshtest.Exit{Code: 3}
	}})
	session, err := dial(t, s).NewSession()
	if err != nil {
		t.Fatal(err)
	}
	var stdout, stderr bytes.Buffer
	session.Stdout, session.Stderr = &stdout, &stderr

	err = session.Run("pult list --json")
	var exit *ssh.ExitError
	if !errors.As(err, &exit) || exit.ExitStatus() != 3 {
		t.Fatalf("Run = %v, want exit status 3", err)
	}
	if got, want := stdout.String(), "operator ran \"pult list --json\"\n"; got != want {
		t.Errorf("stdout = %q, want %q", got, want)
	}
	if got := stderr.String(); got != "a warning\n" {
		t.Errorf("stderr = %q", got)
	}
	if s.Logins() != 1 {
		t.Errorf("Logins = %d, want 1", s.Logins())
	}
}

func TestTerminalResizeAndSignal(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit {
		fmt.Fprintf(s.Stdout, "%s %d %d echo=%d\n", s.PTY.Term, s.PTY.Size.Rows, s.PTY.Size.Cols, s.PTY.Modes[ssh.ECHO])
		size := <-s.Resizes
		fmt.Fprintf(s.Stdout, "%d %d\n", size.Rows, size.Cols)
		return sshtest.Exit{Signal: <-s.Signals}
	}})
	session, err := dial(t, s).NewSession()
	if err != nil {
		t.Fatal(err)
	}
	if err := session.RequestPty("xterm-256color", 40, 100, ssh.TerminalModes{ssh.ECHO: 1}); err != nil {
		t.Fatal(err)
	}
	stdout, err := session.StdoutPipe()
	if err != nil {
		t.Fatal(err)
	}
	lines := bufio.NewReader(stdout)
	if err := session.Shell(); err != nil {
		t.Fatal(err)
	}

	if line, _ := lines.ReadString('\n'); line != "xterm-256color 40 100 echo=1\n" {
		t.Errorf("terminal = %q", line)
	}
	if err := session.WindowChange(50, 120); err != nil {
		t.Fatal(err)
	}
	if line, _ := lines.ReadString('\n'); line != "50 120\n" {
		t.Errorf("after the window change = %q", line)
	}
	if err := session.Signal(ssh.SIGTERM); err != nil {
		t.Fatal(err)
	}
	var exit *ssh.ExitError
	if err := session.Wait(); !errors.As(err, &exit) || exit.Signal() != "TERM" || exit.ExitStatus() != 128+15 {
		t.Fatalf("Wait = %v, want the signal TERM and status 143", err)
	}
}

func TestHeldLoginWaitsAfterTheBanner(t *testing.T) {
	hold := make(chan struct{})
	s := sshtest.Start(t, sshtest.Config{Banner: "check at https://example.com/a\n", Hold: hold})
	banners := make(chan string, 1)
	dialed := make(chan error, 1)
	go func() {
		client, err := ssh.Dial("tcp", s.Addr(), clientConfig(banners))
		if err == nil {
			client.Close()
		}
		dialed <- err
	}()

	if banner := receive(t, banners, "banner"); banner != "check at https://example.com/a\n" {
		t.Errorf("banner = %q", banner)
	}
	select {
	case err := <-dialed:
		t.Fatalf("the login ended while held: %v", err)
	case <-time.After(100 * time.Millisecond):
	}
	close(hold)
	if err := receive(t, dialed, "login"); err != nil {
		t.Fatalf("login after the hold: %v", err)
	}
}

func TestBlackholeKeepsTheConnectionSilent(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{})
	client := dial(t, s)
	if _, _, err := client.SendRequest("keepalive@openssh.com", true, nil); err != nil {
		t.Fatalf("keepalive before: %v", err)
	}

	s.Blackhole()
	replied := make(chan error, 1)
	go func() {
		_, _, err := client.SendRequest("keepalive@openssh.com", true, nil)
		replied <- err
	}()
	select {
	case err := <-replied:
		t.Fatalf("a reply through the blackhole: %v", err)
	case <-time.After(200 * time.Millisecond):
	}

	client.Close()
	if err := receive(t, replied, "end of the keepalive"); err == nil {
		t.Error("keepalive succeeded after the close")
	}
	dial(t, s) // a new connection is not affected
}

func TestDropClosesOpenConnections(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{Handler: func(s *sshtest.Session) sshtest.Exit {
		<-s.Done
		return sshtest.Exit{}
	}})
	client := dial(t, s)
	session, err := client.NewSession()
	if err != nil {
		t.Fatal(err)
	}
	if err := session.Start("sleep"); err != nil {
		t.Fatal(err)
	}

	s.Drop()
	waited := make(chan error, 1)
	go func() { waited <- session.Wait() }()
	if err := receive(t, waited, "end of the session"); err == nil {
		t.Error("Wait succeeded after the drop")
	}
	receive(t, closedClient(client), "end of the client")
	dial(t, s)
	if s.Logins() != 2 {
		t.Errorf("Logins = %d, want 2", s.Logins())
	}
}

func TestHandlerNilRefusesCommands(t *testing.T) {
	s := sshtest.Start(t, sshtest.Config{})
	session, err := dial(t, s).NewSession()
	if err != nil {
		t.Fatal(err)
	}
	if err := session.Run("true"); err == nil || errors.Is(err, io.EOF) {
		t.Fatalf("Run = %v, want a refused exec", err)
	}
}

func closedClient(client *ssh.Client) <-chan error {
	done := make(chan error, 1)
	go func() { done <- client.Wait() }()
	return done
}
