package remote

import (
	"context"
	"errors"
	"fmt"
	"io"
	"sync"
	"time"

	"golang.org/x/crypto/ssh"
)

// NoExit is the exit code when none arrived.
const NoExit = -1

// ErrNoExitStatus is the error of a session that the Machine closed without
// an exit status.
var ErrNoExitStatus = errors.New("the command ended without an exit status")

// terminalType and terminalModes are what a terminal session asks for.
const terminalType = "xterm-256color"

var terminalModes = ssh.TerminalModes{
	ssh.ECHO:          1,
	ssh.TTY_OP_ISPEED: 38400,
	ssh.TTY_OP_OSPEED: 38400,
}

// Size is a terminal size in characters.
type Size struct {
	Rows, Cols int
}

// Command runs cmd without a terminal and streams its output to stdout and
// stderr as it arrives. It returns the exit code; a process ended by a signal
// gives 128 + the signal number. When ctx ends, the process gets SIGTERM, and
// its session closes after the grace period; Command then returns ctx.Err()
// with the exit code if one arrived, or NoExit.
func (c *Conn) Command(ctx context.Context, cmd string, stdout, stderr io.Writer) (int, error) {
	session, err := c.session()
	if err != nil {
		return NoExit, err
	}
	defer session.Close()
	session.Stdout, session.Stderr = stdout, stderr
	if err := session.Start(cmd); err != nil {
		return NoExit, c.sessionError(err)
	}
	waited := make(chan error, 1)
	go func() { waited <- session.Wait() }()

	select {
	case err := <-waited:
		return c.exit(err)
	case <-ctx.Done():
	}
	session.Signal(ssh.SIGTERM)
	select {
	case err := <-waited:
		code, _ := c.exit(err)
		return code, ctx.Err()
	case <-time.After(c.grace):
	}
	// Wait ends once the Machine confirms the close or the connection is
	// lost, so no output arrives after Command returns.
	session.Close()
	<-waited
	return NoExit, ctx.Err()
}

// Terminal is a session with a terminal, for a shell or an interactive
// command. Closing it hangs up the terminal.
type Terminal struct {
	conn    *Conn
	session *ssh.Session
	stdin   io.WriteCloser
	waited  chan struct{}
	code    int
	err     error
}

// Terminal starts cmd in a terminal of the given size, or the login shell
// when cmd is empty. Its output goes to output as it arrives.
func (c *Conn) Terminal(cmd string, size Size, output io.Writer) (*Terminal, error) {
	session, err := c.session()
	if err != nil {
		return nil, err
	}
	t, err := c.startTerminal(session, cmd, size, output)
	if err != nil {
		session.Close()
		return nil, err
	}
	return t, nil
}

func (c *Conn) startTerminal(session *ssh.Session, cmd string, size Size, output io.Writer) (*Terminal, error) {
	if err := session.RequestPty(terminalType, size.Rows, size.Cols, terminalModes); err != nil {
		return nil, c.sessionError(err)
	}
	stdin, err := session.StdinPipe()
	if err != nil {
		return nil, err
	}
	// A terminal sends one stream; a Machine that also sends stderr must not
	// write to output at the same time.
	w := &syncWriter{w: output}
	session.Stdout, session.Stderr = w, w
	if cmd == "" {
		err = session.Shell()
	} else {
		err = session.Start(cmd)
	}
	if err != nil {
		return nil, c.sessionError(err)
	}
	t := &Terminal{conn: c, session: session, stdin: stdin, waited: make(chan struct{})}
	go func() {
		defer close(t.waited)
		t.code, t.err = c.exit(session.Wait())
	}()
	return t, nil
}

// Write sends keys to the terminal.
func (t *Terminal) Write(keys []byte) (int, error) {
	return t.stdin.Write(keys)
}

// Resize tells the terminal its new size.
func (t *Terminal) Resize(size Size) error {
	return t.session.WindowChange(size.Rows, size.Cols)
}

// Wait waits until the terminal's process ends and returns its exit code.
func (t *Terminal) Wait() (int, error) {
	<-t.waited
	return t.code, t.err
}

// Close hangs up the terminal; Wait then returns.
func (t *Terminal) Close() error {
	return t.session.Close()
}

func (c *Conn) session() (*ssh.Session, error) {
	session, err := c.client.NewSession()
	if err != nil {
		return nil, c.sessionError(err)
	}
	return session, nil
}

// exit turns the end of a session into its exit code.
func (c *Conn) exit(err error) (int, error) {
	var exitErr *ssh.ExitError
	switch {
	case err == nil:
		return 0, nil
	case errors.As(err, &exitErr):
		return exitErr.ExitStatus(), nil
	}
	return NoExit, c.sessionError(err)
}

// sessionError names a lost connection as such; any other error stays as
// it is.
func (c *Conn) sessionError(err error) error {
	if c.lost() {
		return c.Err()
	}
	var missing *ssh.ExitMissingError
	if errors.As(err, &missing) {
		return ErrNoExitStatus
	}
	return fmt.Errorf("session: %w", err)
}

type syncWriter struct {
	mu sync.Mutex
	w  io.Writer
}

func (s *syncWriter) Write(p []byte) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.w.Write(p)
}
