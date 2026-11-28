package core

import "errors"

// ErrInvalid marks an input the Core refuses before it does anything: a
// Machine without a name, an Action that does not validate, a value outside
// its Parameter. The error's text stays the text of the fault.
var ErrInvalid = errors.New("invalid input")

type invalidError struct{ err error }

func (e invalidError) Error() string   { return e.err.Error() }
func (e invalidError) Unwrap() []error { return []error{ErrInvalid, e.err} }

// invalid marks err as an invalid input; nil stays nil.
func invalid(err error) error {
	if err == nil {
		return nil
	}
	return invalidError{err}
}
