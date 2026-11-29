package main

import (
	"crypto"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"github.com/stevetosak/pult/fingerprint"
	"golang.org/x/crypto/ssh"
)

// hostKeyDirs are where SSH servers keep their host keys: OpenSSH in
// /etc/ssh, with a .pub file beside each key, and Tailscale SSH in its state
// directory, as private keys only (PKCS#8 PEM, which ssh-keygen 8.9 does not
// read). The second is readable only by root.
var hostKeyDirs = []string{"/etc/ssh", "/var/lib/tailscale/ssh"}

// hostKey prints the fingerprint of each host key of the Machine, for the
// Operator to compare with the one the app shows at the first connection:
// the standard line as ssh-keygen -l has it, and below it the hash in the
// groups the app shows. It prints public values only.
func hostKey(args []string, sys *system) int {
	if len(args) > 0 {
		fmt.Fprintf(sys.stderr, "pult host-key: unexpected argument %q\n%s", args[0], usage)
		return exitUsage
	}
	found, unreadable := 0, false
	for _, dir := range sys.hostKeyDirs {
		keys, err := readHostKeys(dir)
		for _, k := range keys {
			fp := ssh.FingerprintSHA256(k)
			fmt.Fprintf(sys.stdout, "%s %s %s\n", k.Type(), fp, dir)
			fmt.Fprintf(sys.stdout, "  %s\n", strings.Join(fingerprint.Groups(fp), " "))
			found++
		}
		if errors.Is(err, fs.ErrPermission) {
			unreadable = true
			fmt.Fprintf(sys.stderr, "pult host-key: %s needs root: run sudo %s host-key\n", dir, sys.self)
		} else if err != nil && !errors.Is(err, fs.ErrNotExist) {
			fmt.Fprintf(sys.stderr, "pult host-key: %v\n", err)
		}
	}
	if found == 0 {
		if !unreadable {
			fmt.Fprintln(sys.stderr, "pult host-key: no host keys found in "+strings.Join(sys.hostKeyDirs, ", "))
		}
		return exitFaults
	}
	return exitOK
}

// readHostKeys reads the keys ssh_host_*_key in dir: from the .pub file when
// there is one, else from the private key.
func readHostKeys(dir string) ([]ssh.PublicKey, error) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return nil, err
	}
	names := map[string]bool{}
	for _, e := range entries {
		names[e.Name()] = true
	}
	var private []string
	for name := range names {
		if strings.HasPrefix(name, "ssh_host_") && strings.HasSuffix(name, "_key") {
			private = append(private, name)
		}
	}
	sort.Strings(private)
	var keys []ssh.PublicKey
	var errs []error
	for _, name := range private {
		k, err := readHostKey(filepath.Join(dir, name), names[name+".pub"])
		if err != nil {
			errs = append(errs, err)
			continue
		}
		keys = append(keys, k)
	}
	return keys, errors.Join(errs...)
}

func readHostKey(path string, hasPub bool) (ssh.PublicKey, error) {
	if hasPub {
		text, err := os.ReadFile(path + ".pub")
		if err != nil {
			return nil, err
		}
		k, _, _, _, err := ssh.ParseAuthorizedKey(text)
		if err != nil {
			return nil, fmt.Errorf("%s.pub: %w", path, err)
		}
		return k, nil
	}
	text, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	raw, err := ssh.ParseRawPrivateKey(text)
	if err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	signer, ok := raw.(crypto.Signer)
	if !ok {
		return nil, fmt.Errorf("%s: not a signing key", path)
	}
	k, err := ssh.NewPublicKey(signer.Public())
	if err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	return k, nil
}
