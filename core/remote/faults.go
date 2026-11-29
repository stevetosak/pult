package remote

import (
	"context"
	"errors"
	"net"
	"syscall"
)

// The kinds of a failed connect that Dial tells apart, so that the app can say
// what to check. When Dial knows the cause, its error is one of them
// (errors.Is) and keeps the text of the error as it came.
var (
	// ErrUnknownHost: the name of the address did not resolve.
	ErrUnknownHost = errors.New("unknown host")
	// ErrRefused: the host answered, but nothing listens on the port.
	ErrRefused = errors.New("connection refused")
	// ErrUnreachable: the phone has no route to the host, for example with no
	// network or with the tunnel down.
	ErrUnreachable = errors.New("host unreachable")
	// ErrTimeout: the host did not answer in time.
	ErrTimeout = errors.New("no answer in time")
	// ErrLoginRefused: the Machine showed the expected host key and then
	// refused the login, for example a Tailscale SSH rule that does not let
	// the user in.
	ErrLoginRefused = errors.New("login refused")
)

// faultError is an error of one of the kinds above; its text is the text of
// the error as it came.
type faultError struct{ kind, err error }

func (e *faultError) Error() string   { return e.err.Error() }
func (e *faultError) Unwrap() []error { return []error{e.kind, e.err} }

func fault(kind, err error) error {
	return &faultError{kind: kind, err: err}
}

// dialFault gives an error of the TCP dial its kind; an error of no known kind
// stays as it is.
func dialFault(err error) error {
	var dns *net.DNSError
	switch {
	case errors.Is(err, context.Canceled):
		return err
	case errors.As(err, &dns) && dns.IsTimeout:
		return fault(ErrTimeout, err)
	case errors.As(err, &dns):
		return fault(ErrUnknownHost, err)
	case errors.Is(err, syscall.ECONNREFUSED):
		return fault(ErrRefused, err)
	case errors.Is(err, syscall.ENETUNREACH), errors.Is(err, syscall.EHOSTUNREACH):
		return fault(ErrUnreachable, err)
	case isTimeout(err):
		return fault(ErrTimeout, err)
	}
	return err
}

func isTimeout(err error) bool {
	var ne net.Error
	return errors.As(err, &ne) && ne.Timeout()
}

// handshakeFault gives a failed SSH handshake its kind. A handshake that got
// past the host key check and then failed, but not on the network, is a
// refused login. x/crypto/ssh has no error type for a refusal: a server that
// offers only the "none" login closes the connection when it refuses, which
// the client sees as EOF, and one that offers other methods ends with a text.
func handshakeFault(err error, keyChecked bool) error {
	var ne net.Error
	if keyChecked && !errors.As(err, &ne) {
		return fault(ErrLoginRefused, err)
	}
	return err
}
