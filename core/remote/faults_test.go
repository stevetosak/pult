package remote

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"syscall"
	"testing"
)

var kinds = []error{ErrUnknownHost, ErrRefused, ErrUnreachable, ErrTimeout, ErrLoginRefused}

// kindOf returns the one kind err is, or nil.
func kindOf(t *testing.T, err error) error {
	t.Helper()
	var found error
	for _, k := range kinds {
		if errors.Is(err, k) {
			if found != nil {
				t.Fatalf("%v is both %v and %v", err, found, k)
			}
			found = k
		}
	}
	return found
}

func dialErr(errno syscall.Errno) error {
	return &net.OpError{Op: "dial", Net: "tcp", Err: os.NewSyscallError("connect", errno)}
}

func TestDialFaultKinds(t *testing.T) {
	for _, tc := range []struct {
		name string
		err  error
		want error
	}{
		{"name not found", &net.OpError{Op: "dial", Net: "tcp", Err: &net.DNSError{Err: "no such host", Name: "nohost.invalid", IsNotFound: true}}, ErrUnknownHost},
		{"resolver failure", &net.DNSError{Err: "server misbehaving", Name: "laptop"}, ErrUnknownHost},
		{"resolver timeout", &net.DNSError{Err: "i/o timeout", Name: "laptop", IsTimeout: true}, ErrTimeout},
		{"refused", dialErr(syscall.ECONNREFUSED), ErrRefused},
		{"no network", dialErr(syscall.ENETUNREACH), ErrUnreachable},
		{"no route", dialErr(syscall.EHOSTUNREACH), ErrUnreachable},
		{"connect timed out", dialErr(syscall.ETIMEDOUT), ErrTimeout},
		{"cancelled", fmt.Errorf("dial: %w", context.Canceled), nil},
		{"other", errors.New("something else"), nil},
	} {
		t.Run(tc.name, func(t *testing.T) {
			got := dialFault(tc.err)
			if k := kindOf(t, got); k != tc.want {
				t.Errorf("kind = %v, want %v", k, tc.want)
			}
			if got.Error() != tc.err.Error() {
				t.Errorf("text = %q, want the text as it came, %q", got, tc.err)
			}
			if !errors.Is(got, tc.err) {
				t.Errorf("the fault does not wrap the error as it came")
			}
		})
	}
}

func TestHandshakeFaultKinds(t *testing.T) {
	refused := errors.New("ssh: handshake failed: ssh: unable to authenticate, attempted methods [none], no supported methods remain")
	for _, tc := range []struct {
		name       string
		err        error
		keyChecked bool
		want       error
	}{
		{"refused after the key", refused, true, ErrLoginRefused},
		{"closed after the key", fmt.Errorf("ssh: handshake failed: %w", io.EOF), true, ErrLoginRefused},
		{"broke after the key", fmt.Errorf("ssh: handshake failed: %w", dialErr(syscall.ECONNRESET)), true, nil},
		{"failed before the key", errors.New("ssh: handshake failed: ssh: overflow reading version string"), false, nil},
	} {
		t.Run(tc.name, func(t *testing.T) {
			got := handshakeFault(tc.err, tc.keyChecked)
			if k := kindOf(t, got); k != tc.want {
				t.Errorf("kind = %v, want %v", k, tc.want)
			}
			if got.Error() != tc.err.Error() {
				t.Errorf("text = %q, want %q", got, tc.err)
			}
		})
	}
}
