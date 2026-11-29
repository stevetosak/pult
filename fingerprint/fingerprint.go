// Package fingerprint is the form in which Pult shows the SHA-256 fingerprint
// of an SSH host key for a person to compare: its hash in groups of four
// characters. The app and `pult host-key` both show it, so the Operator
// compares the phone and the Machine group by group.
package fingerprint

import "strings"

// Size is the number of characters in a group.
const Size = 4

// prefix starts a fingerprint as ssh-keygen -l prints it.
const prefix = "SHA256:"

// Groups returns the hash of a fingerprint as ssh-keygen -l prints it
// ("SHA256:" and the unpadded base64 of the hash) in groups of Size
// characters; the last group can be shorter. A fingerprint without the
// prefix is grouped whole.
func Groups(fp string) []string {
	hash := strings.TrimPrefix(fp, prefix)
	var groups []string
	for len(hash) > Size {
		groups = append(groups, hash[:Size])
		hash = hash[Size:]
	}
	if hash != "" {
		groups = append(groups, hash)
	}
	return groups
}
