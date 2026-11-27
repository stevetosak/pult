package remote

import "golang.org/x/crypto/ssh"

// Login is how the Core proves who it is to a Machine.
type Login interface {
	AuthMethods() []ssh.AuthMethod
}

// None logs in with no key. The client then sends only the "none" method,
// which Tailscale SSH accepts for a tailnet identity its rules allow.
type None struct{}

// AuthMethods is empty: x/crypto/ssh always tries "none" first.
func (None) AuthMethods() []ssh.AuthMethod {
	return nil
}
