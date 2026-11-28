package remote

import (
	"bytes"
	"fmt"
	"slices"

	"golang.org/x/crypto/ssh"
)

// hostKeyAlgorithms are the host key algorithms the first connection offers,
// the preferred first. A pin then offers only its own algorithm, so the key
// the Machine shows never follows the library's preference order.
var hostKeyAlgorithms = []string{
	ssh.KeyAlgoED25519,
	ssh.KeyAlgoECDSA256,
	ssh.KeyAlgoRSASHA256,
}

// HostKey is a Machine's SSH host key and the algorithm it was shown with.
type HostKey struct {
	Algorithm string
	Key       ssh.PublicKey
}

// Fingerprint is the key's SHA-256 fingerprint, as ssh-keygen -l prints it.
func (k HostKey) Fingerprint() string {
	return ssh.FingerprintSHA256(k.Key)
}

// Wire is the key in the SSH wire form, as a pin stores it.
func (k HostKey) Wire() []byte {
	return k.Key.Marshal()
}

func (k HostKey) String() string {
	return k.Algorithm + " " + k.Fingerprint()
}

// ParseHostKey reads a stored pin back.
func ParseHostKey(algorithm string, wire []byte) (HostKey, error) {
	if !slices.Contains(hostKeyAlgorithms, algorithm) {
		return HostKey{}, fmt.Errorf("host key algorithm %q is not one the Core offers", algorithm)
	}
	key, err := ssh.ParsePublicKey(wire)
	if err != nil {
		return HostKey{}, fmt.Errorf("host key: %w", err)
	}
	if got := algorithmFor(key); got != algorithm {
		return HostKey{}, fmt.Errorf("host key of type %s stored for algorithm %s", key.Type(), algorithm)
	}
	return HostKey{Algorithm: algorithm, Key: key}, nil
}

// algorithmFor is the algorithm among hostKeyAlgorithms that shows a key of
// this type: an RSA key is only ever offered as rsa-sha2-256.
func algorithmFor(key ssh.PublicKey) string {
	if key.Type() == ssh.KeyAlgoRSA {
		return ssh.KeyAlgoRSASHA256
	}
	return key.Type()
}

func sameKey(a, b ssh.PublicKey) bool {
	return bytes.Equal(a.Marshal(), b.Marshal())
}

// UnpinnedError is the result of a connection with no pin: the login stopped
// after the handshake, and Key is what the Machine showed, for the Operator to
// confirm.
type UnpinnedError struct {
	Key HostKey
}

func (e *UnpinnedError) Error() string {
	return "host key not confirmed yet: " + e.Key.String()
}

// HostKeyMismatchError stops a connection whose Machine shows another key than
// the pinned one.
type HostKeyMismatchError struct {
	Pinned, Shown HostKey
}

func (e *HostKeyMismatchError) Error() string {
	return fmt.Sprintf("host key changed: pinned %s, shown %s", e.Pinned, e.Shown)
}
