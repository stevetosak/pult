package fingerprint_test

import (
	"slices"
	"strings"
	"testing"

	"github.com/stevetosak/pult/fingerprint"
)

func TestGroups(t *testing.T) {
	for _, tc := range []struct {
		in   string
		want []string
	}{
		// A SHA-256 hash is 43 characters of base64: ten groups of four and one of three.
		{"SHA256:abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMN+/Q", []string{
			"abcd", "efgh", "ijkl", "mnop", "qrst", "uvwx", "yzAB", "CDEF", "GHIJ", "KLMN", "+/Q",
		}},
		{"SHA256:abcdefgh", []string{"abcd", "efgh"}},
		{"SHA256:abcde", []string{"abcd", "e"}},
		{"SHA256:abcd", []string{"abcd"}},
		{"abcdef", []string{"abcd", "ef"}},
		{"SHA256:", nil},
	} {
		got := fingerprint.Groups(tc.in)
		if !slices.Equal(got, tc.want) {
			t.Errorf("Groups(%q) = %q, want %q", tc.in, got, tc.want)
		}
		if joined := strings.Join(got, ""); joined != strings.TrimPrefix(tc.in, "SHA256:") {
			t.Errorf("Groups(%q) joined = %q: a character is lost or added", tc.in, joined)
		}
	}
}
