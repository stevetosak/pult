package main

import (
	"context"
	"errors"
	"maps"
	"testing"
)

func TestParseValues(t *testing.T) {
	got, err := parseValues([]string{"hours=3", "note=a=b c"})
	if err != nil {
		t.Fatal(err)
	}
	if want := map[string]string{"hours": "3", "note": "a=b c"}; !maps.Equal(got, want) {
		t.Errorf("parseValues = %v, want %v", got, want)
	}
	for _, bad := range [][]string{{"hours"}, {"=3"}, {"hours=1", "hours=2"}} {
		if _, err := parseValues(bad); err == nil {
			t.Errorf("parseValues(%q) succeeded", bad)
		}
	}
}

func TestDispatchRefusesAnUnknownCommandLine(t *testing.T) {
	for _, args := range [][]string{{"machine"}, {"machine", "add", "laptop"}, {"pin"}, {"run", "laptop"}, {"reboot"}} {
		if _, err := dispatch(context.Background(), &cli{}, args); !errors.Is(err, errUsage) {
			t.Errorf("dispatch(%q) = %v, want errUsage", args, err)
		}
	}
}
