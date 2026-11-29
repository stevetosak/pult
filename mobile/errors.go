package mobile

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"runtime/debug"

	"github.com/stevetosak/pult/action"
	"github.com/stevetosak/pult/core"
	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/core/store"
)

// The codes of the Bridge's errors. Every error the Bridge returns is the JSON
// text of a bridgeError, so Kotlin reads one code instead of matching on words.
const (
	// CodeUnpinned: the Machine has no host key pin. Key is the key it showed,
	// for the Operator to confirm with PinHostKey.
	CodeUnpinned = "unpinned"
	// CodeHostKeyChanged: the Machine showed another key than the pinned one.
	// Pinned and Key are the two keys.
	CodeHostKeyChanged = "hostKeyChanged"
	// CodeNotConfirmed: the Action is not confirmed as the Machine shows it now.
	CodeNotConfirmed = "notConfirmed"
	// CodeWrongKind: the Action is of the other Kind.
	CodeWrongKind = "wrongKind"
	// CodeConnectionLost: the connection ended. The next call connects again.
	CodeConnectionLost = "connectionLost"
	// CodeStopped: the Operator stopped the call (Cancel or Close).
	CodeStopped = "stopped"
	// The codes of a failed connect whose cause the Core knows; Message is the
	// error as it came.
	//
	// CodeUnknownHost: the name of the address did not resolve.
	CodeUnknownHost = "unknownHost"
	// CodeRefused: the host answered, but nothing listens on the port.
	CodeRefused = "refused"
	// CodeUnreachable: the phone has no route to the host.
	CodeUnreachable = "unreachable"
	// CodeTimeout: the host did not answer in time.
	CodeTimeout = "timeout"
	// CodeLoginRefused: the Machine showed its pinned key, then refused the
	// login.
	CodeLoginRefused = "loginRefused"
	// CodeNotFound: no Machine has the id.
	CodeNotFound = "notFound"
	// CodeInvalid: the Core refused an input before it did anything.
	CodeInvalid = "invalid"
	// CodePanic: a fault in the Core. Detail holds the Go stack.
	CodePanic = "panic"
	// CodeInternal: any other fault; Message says what.
	CodeInternal = "internal"
)

// bridgeError is the JSON shape of an error that crosses the Bridge. Kotlin gets its
// text as the exception's message.
type bridgeError struct {
	Code    string `json:"code"`
	Message string `json:"message"`
	// Key is the key the Machine showed (unpinned, hostKeyChanged).
	Key *hostKeyJSON `json:"key,omitempty"`
	// Pinned is the pinned key (hostKeyChanged).
	Pinned *hostKeyJSON `json:"pinned,omitempty"`
	// ExitCode is the exit code of a command that ended with a fault, when
	// one arrived (a stopped Run that ended on SIGTERM).
	ExitCode *int `json:"exitCode,omitempty"`
	// Detail is the Go stack of a panic.
	Detail string `json:"detail,omitempty"`
	// Faults are the faults of an invalid input, each with the field it
	// names: for the values of a Run, the Parameter's name, so that the form
	// shows each one at its field.
	Faults []faultJSON `json:"faults,omitempty"`
}

type faultJSON struct {
	Field   string `json:"field"`
	Message string `json:"message"`
}

func (e *bridgeError) Error() string {
	text, err := json.Marshal(e)
	if err != nil {
		return fmt.Sprintf(`{"code":%q,"message":%q}`, CodeInternal, err.Error())
	}
	return string(text)
}

// toBridge maps an error of the Core to the Bridge's error; nil stays nil.
func toBridge(err error) error {
	if err == nil {
		return nil
	}
	var bridged *bridgeError
	if errors.As(err, &bridged) {
		return bridged
	}
	e := &bridgeError{Code: CodeInternal, Message: err.Error()}
	var unpinned *remote.UnpinnedError
	var mismatch *remote.HostKeyMismatchError
	switch {
	case errors.As(err, &unpinned):
		e.Code, e.Key = CodeUnpinned, newHostKeyJSON(unpinned.Key)
	case errors.As(err, &mismatch):
		e.Code, e.Key, e.Pinned = CodeHostKeyChanged, newHostKeyJSON(mismatch.Shown), newHostKeyJSON(mismatch.Pinned)
	case errors.Is(err, core.ErrNotConfirmed):
		e.Code = CodeNotConfirmed
	case errors.Is(err, core.ErrWrongKind):
		e.Code = CodeWrongKind
	case errors.Is(err, context.Canceled):
		e.Code = CodeStopped
	case errors.Is(err, remote.ErrConnectionLost):
		e.Code = CodeConnectionLost
	case errors.Is(err, remote.ErrUnknownHost):
		e.Code = CodeUnknownHost
	case errors.Is(err, remote.ErrRefused):
		e.Code = CodeRefused
	case errors.Is(err, remote.ErrUnreachable):
		e.Code = CodeUnreachable
	case errors.Is(err, remote.ErrTimeout):
		e.Code = CodeTimeout
	case errors.Is(err, remote.ErrLoginRefused):
		e.Code = CodeLoginRefused
	case errors.Is(err, store.ErrNotFound):
		e.Code = CodeNotFound
	case errors.Is(err, core.ErrInvalid):
		e.Code = CodeInvalid
		var faults action.Faults
		if errors.As(err, &faults) {
			for _, f := range faults {
				e.Faults = append(e.Faults, faultJSON{Field: f.Path, Message: f.Message})
			}
		}
	}
	return e
}

// withExitCode adds the exit code to a fault, when one arrived.
func withExitCode(err error, code int) error {
	var e *bridgeError
	if code != remote.NoExit && errors.As(err, &e) {
		e.ExitCode = &code
	}
	return err
}

func invalidf(format string, args ...any) error {
	return &bridgeError{Code: CodeInvalid, Message: fmt.Sprintf(format, args...)}
}

// recoverTo turns a panic into a CodePanic error in *err. Every exported call
// and every goroutine of the Bridge defers it, so a fault in the Core never
// ends the app.
func recoverTo(err *error) {
	if r := recover(); r != nil {
		*err = &bridgeError{Code: CodePanic, Message: fmt.Sprint(r), Detail: string(debug.Stack())}
	}
}

// guard runs fn, maps its error and turns a panic into an error.
func guard(fn func() error) (err error) {
	defer recoverTo(&err)
	return toBridge(fn())
}

// guardJSON runs fn and returns its result as JSON text.
func guardJSON(fn func() (any, error)) (text string, err error) {
	defer recoverTo(&err)
	v, err := fn()
	if err != nil {
		return "", toBridge(err)
	}
	b, err := json.Marshal(v)
	if err != nil {
		return "", toBridge(err)
	}
	return string(b), nil
}
