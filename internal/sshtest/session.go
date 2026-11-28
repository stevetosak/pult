package sshtest

import (
	"encoding/binary"
	"errors"
	"io"

	"golang.org/x/crypto/ssh"
)

// queueSize is how many window changes and signals wait for a handler. A
// handler that gets more must read them, or the session's requests stop.
const queueSize = 16

// Handler runs one command or shell and returns how it ended.
type Handler func(s *Session) Exit

// Exit is how a session ends: an exit status, or the signal that ended the
// process when Signal is set.
type Exit struct {
	Code   int
	Signal string // a signal name without "SIG", for example "TERM"
}

// Session is one command or shell, as the client asked for it.
type Session struct {
	User    string
	Command string // the exec command; empty for a shell
	PTY     *PTY   // the terminal the client asked for; nil without one

	Stdin  io.Reader
	Stdout io.Writer
	Stderr io.Writer

	// Resizes receives the window changes, Signals the signal names.
	Resizes <-chan Size
	Signals <-chan string
	// Done is closed when the client closes the session or the connection
	// ends.
	Done <-chan struct{}
}

// PTY is a terminal request.
type PTY struct {
	Term  string
	Size  Size
	Modes ssh.TerminalModes
}

// Size is a terminal size in characters.
type Size struct {
	Rows, Cols int
}

// serveSession answers the requests of one session channel until the client
// closes it or the connection ends. Only the first exec or shell starts the
// handler.
func serveSession(handler Handler, user string, ch ssh.Channel, requests <-chan *ssh.Request) {
	resizes := make(chan Size, queueSize)
	signals := make(chan string, queueSize)
	done := make(chan struct{})
	defer close(done)
	finished := make(chan struct{})
	session := &Session{
		User:    user,
		Stdin:   ch,
		Stdout:  ch,
		Stderr:  ch.Stderr(),
		Resizes: resizes,
		Signals: signals,
		Done:    done,
	}
	started := false

	for req := range requests {
		switch req.Type {
		case "pty-req":
			pty, err := parsePTY(req.Payload)
			ok := err == nil && !started
			if ok {
				session.PTY = pty
			}
			req.Reply(ok, nil)
		case "exec", "shell":
			command, err := parseCommand(req.Type, req.Payload)
			if err != nil || started || handler == nil {
				req.Reply(false, nil)
				continue
			}
			started = true
			session.Command = command
			req.Reply(true, nil)
			go run(handler, session, ch, finished)
		case "window-change":
			if size, err := parseWindowChange(req.Payload); err == nil {
				deliver(resizes, size, finished)
			}
		case "signal":
			var msg struct{ Signal string }
			if err := ssh.Unmarshal(req.Payload, &msg); err == nil {
				deliver(signals, msg.Signal, finished)
			}
		default: // env and subsystem, which a Machine may refuse too
			if req.WantReply {
				req.Reply(false, nil)
			}
		}
	}
}

// deliver queues v for the handler, unless the handler has returned.
func deliver[T any](queue chan<- T, v T, finished <-chan struct{}) {
	select {
	case queue <- v:
	case <-finished:
	}
}

func run(handler Handler, session *Session, ch ssh.Channel, finished chan<- struct{}) {
	defer close(finished)
	exit := handler(session)
	ch.CloseWrite()
	if exit.Signal != "" {
		ch.SendRequest("exit-signal", false, ssh.Marshal(struct {
			Signal     string
			CoreDumped bool
			Error      string
			Lang       string
		}{Signal: exit.Signal}))
	} else {
		ch.SendRequest("exit-status", false, ssh.Marshal(struct{ Status uint32 }{uint32(exit.Code)}))
	}
	ch.Close()
}

func parseCommand(requestType string, payload []byte) (string, error) {
	if requestType == "shell" {
		return "", nil
	}
	var msg struct{ Command string }
	err := ssh.Unmarshal(payload, &msg)
	return msg.Command, err
}

// parsePTY reads a pty-req (RFC 4254, section 6.2).
func parsePTY(payload []byte) (*PTY, error) {
	var msg struct {
		Term                      string
		Cols, Rows, Width, Height uint32
		Modes                     string
	}
	if err := ssh.Unmarshal(payload, &msg); err != nil {
		return nil, err
	}
	modes, err := parseModes([]byte(msg.Modes))
	if err != nil {
		return nil, err
	}
	return &PTY{
		Term:  msg.Term,
		Size:  Size{Rows: int(msg.Rows), Cols: int(msg.Cols)},
		Modes: modes,
	}, nil
}

// parseModes reads the encoded terminal modes: an opcode and a uint32 value
// for each, up to the opcode 0 (RFC 4254, section 8).
func parseModes(b []byte) (ssh.TerminalModes, error) {
	modes := ssh.TerminalModes{}
	for len(b) > 0 {
		opcode := b[0]
		if opcode == 0 {
			return modes, nil
		}
		if opcode >= 160 || len(b) < 5 {
			return nil, errors.New("bad terminal modes")
		}
		modes[opcode] = binary.BigEndian.Uint32(b[1:5])
		b = b[5:]
	}
	return modes, nil
}

// parseWindowChange reads a window-change (RFC 4254, section 6.7).
func parseWindowChange(payload []byte) (Size, error) {
	var msg struct{ Cols, Rows, Width, Height uint32 }
	if err := ssh.Unmarshal(payload, &msg); err != nil {
		return Size{}, err
	}
	return Size{Rows: int(msg.Rows), Cols: int(msg.Cols)}, nil
}
