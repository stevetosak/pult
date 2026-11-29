package main

import (
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"encoding/pem"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/stevetosak/pult/fingerprint"
	"golang.org/x/crypto/ssh"
)

// openSSHDir writes an ed25519 host key as OpenSSH does: a private key that
// the test cannot parse, and its .pub file.
func openSSHDir(t *testing.T) (string, ssh.PublicKey) {
	t.Helper()
	dir := t.TempDir()
	pub, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	k, err := ssh.NewPublicKey(pub)
	if err != nil {
		t.Fatal(err)
	}
	write(t, filepath.Join(dir, "ssh_host_ed25519_key"), "not parsed: the .pub file is read\n")
	write(t, filepath.Join(dir, "ssh_host_ed25519_key.pub"), string(ssh.MarshalAuthorizedKey(k)))
	return dir, k
}

// tailscaleDir writes host keys as Tailscale SSH does: PKCS#8 PEM private
// keys with no .pub file.
func tailscaleDir(t *testing.T) (string, []ssh.PublicKey) {
	t.Helper()
	dir := t.TempDir()
	_, edKey, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	ecKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	var keys []ssh.PublicKey
	for name, priv := range map[string]any{"ssh_host_ecdsa_key": ecKey, "ssh_host_ed25519_key": edKey} {
		der, err := x509.MarshalPKCS8PrivateKey(priv)
		if err != nil {
			t.Fatal(err)
		}
		write(t, filepath.Join(dir, name), string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})))
	}
	for _, pub := range []any{&ecKey.PublicKey, edKey.Public()} { // sorted by file name
		k, err := ssh.NewPublicKey(pub)
		if err != nil {
			t.Fatal(err)
		}
		keys = append(keys, k)
	}
	return dir, keys
}

func write(t *testing.T, path, text string) {
	t.Helper()
	if err := os.WriteFile(path, []byte(text), 0o600); err != nil {
		t.Fatal(err)
	}
}

// line is what pult host-key prints for a key: the standard line, and the
// hash in groups below it.
func line(k ssh.PublicKey, dir string) string {
	fp := ssh.FingerprintSHA256(k)
	return k.Type() + " " + fp + " " + dir + "\n" + "  " + strings.Join(fingerprint.Groups(fp), " ") + "\n"
}

func TestHostKeyPrintsTheFingerprintsOfBothServers(t *testing.T) {
	openssh, opensshKey := openSSHDir(t)
	tailscale, tailscaleKeys := tailscaleDir(t)
	fx := newFixture(t, testFile)
	fx.sys.hostKeyDirs = []string{openssh, tailscale}

	fx.wantExit(fx.pult("host-key"), exitOK)
	want := line(opensshKey, openssh) + line(tailscaleKeys[0], tailscale) + line(tailscaleKeys[1], tailscale)
	if fx.stdout.String() != want {
		t.Errorf("stdout =\n%s\nwant\n%s", fx.stdout.String(), want)
	}
	if strings.Contains(fx.stdout.String(), "PRIVATE") || fx.stderr.Len() != 0 {
		t.Errorf("stdout %q, stderr %q", fx.stdout.String(), fx.stderr.String())
	}
}

func TestHostKeyAsksForRootWhenADirectoryIsClosed(t *testing.T) {
	if os.Getuid() == 0 {
		t.Skip("root reads every directory")
	}
	openssh, opensshKey := openSSHDir(t)
	closed, _ := tailscaleDir(t)
	if err := os.Chmod(closed, 0o000); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.Chmod(closed, 0o700) })
	fx := newFixture(t, testFile)
	fx.sys.hostKeyDirs = []string{openssh, closed}
	fx.sys.self = "/home/operator/.local/bin/pult"

	fx.wantExit(fx.pult("host-key"), exitOK)
	if fx.stdout.String() != line(opensshKey, openssh) {
		t.Errorf("stdout = %q", fx.stdout.String())
	}
	fx.wantStderr(closed + " needs root: run sudo /home/operator/.local/bin/pult host-key")
}

func TestHostKeyFailsWithNoKeys(t *testing.T) {
	fx := newFixture(t, testFile)
	fx.sys.hostKeyDirs = []string{t.TempDir(), filepath.Join(t.TempDir(), "missing")}
	fx.wantExit(fx.pult("host-key"), exitFaults)
	fx.wantStderr("no host keys found")
}
