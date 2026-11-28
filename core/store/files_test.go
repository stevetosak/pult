package store

import (
	"errors"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/stevetosak/pult/action"
)

func openTemp(t *testing.T) (*Files, string) {
	t.Helper()
	dir := t.TempDir()
	f, err := OpenFiles(dir)
	if err != nil {
		t.Fatal(err)
	}
	return f, dir
}

func exampleMachine() Machine {
	return Machine{
		ID: "m1", Name: "laptop", Address: "192.0.2.10:22", User: "operator", Login: "none",
		HostKey:    &HostKeyPin{Algorithm: "ssh-ed25519", Key: []byte{1, 2, 3}},
		ActionPins: map[string]ActionPin{"keep-awake": {Pin: "v1-abc", Action: action.Action{ID: "keep-awake", Title: "Keep awake", Run: "keep-awake"}}},
	}
}

func TestEmptyStoreHasNothing(t *testing.T) {
	f, _ := openTemp(t)
	ms, err := f.Machines()
	if err != nil || len(ms) != 0 {
		t.Fatalf("Machines() = %v, %v; want none", ms, err)
	}
	if _, err := f.Machine("m1"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("Machine(m1) error = %v; want ErrNotFound", err)
	}
	runs, err := f.Runs("m1")
	if err != nil || len(runs) != 0 {
		t.Fatalf("Runs() = %v, %v; want none", runs, err)
	}
}

func TestMachineRoundTripAcrossOpens(t *testing.T) {
	f, dir := openTemp(t)
	want := exampleMachine()
	if err := f.PutMachine(want); err != nil {
		t.Fatal(err)
	}
	reopened, err := OpenFiles(dir)
	if err != nil {
		t.Fatal(err)
	}
	got, err := reopened.Machine("m1")
	if err != nil {
		t.Fatal(err)
	}
	if got.Name != want.Name || got.Address != want.Address || got.HostKey.Algorithm != "ssh-ed25519" ||
		string(got.HostKey.Key) != string(want.HostKey.Key) || got.ActionPins["keep-awake"].Pin != "v1-abc" || got.ActionPins["keep-awake"].Action.Run != "keep-awake" {
		t.Fatalf("Machine after reopen = %+v; want %+v", got, want)
	}
}

func TestPutMachineReplacesAndDeleteRemoves(t *testing.T) {
	f, _ := openTemp(t)
	m := exampleMachine()
	if err := f.PutMachine(m); err != nil {
		t.Fatal(err)
	}
	m.Name = "renamed"
	if err := f.PutMachine(m); err != nil {
		t.Fatal(err)
	}
	ms, _ := f.Machines()
	if len(ms) != 1 || ms[0].Name != "renamed" {
		t.Fatalf("Machines() = %+v; want one, renamed", ms)
	}
	if err := f.DeleteMachine("m1"); err != nil {
		t.Fatal(err)
	}
	if err := f.DeleteMachine("m1"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("second DeleteMachine error = %v; want ErrNotFound", err)
	}
}

func TestPutMachineNeedsAnID(t *testing.T) {
	f, _ := openTemp(t)
	if err := f.PutMachine(Machine{Name: "x"}); err == nil {
		t.Fatal("PutMachine without id succeeded")
	}
}

func TestFilesArePrivateAndNoTemporaryFileStays(t *testing.T) {
	f, dir := openTemp(t)
	if err := f.PutMachine(exampleMachine()); err != nil {
		t.Fatal(err)
	}
	if err := f.AddRun(Run{MachineID: "m1", ActionID: "a"}); err != nil {
		t.Fatal(err)
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatal(err)
	}
	if len(entries) != 2 {
		t.Fatalf("directory holds %v; want only %s and %s", entries, machinesFile, historyFile)
	}
	for _, e := range entries {
		info, err := e.Info()
		if err != nil {
			t.Fatal(err)
		}
		if info.Mode().Perm() != fileMode {
			t.Errorf("%s has mode %v; want %v", e.Name(), info.Mode().Perm(), os.FileMode(fileMode))
		}
	}
}

func TestHistoryIsPerMachineNewestFirst(t *testing.T) {
	f, _ := openTemp(t)
	start := time.Date(2026, 11, 27, 12, 0, 0, 0, time.UTC)
	for i, m := range []string{"m1", "m2", "m1"} {
		r := Run{MachineID: m, ActionID: "a", Start: start.Add(time.Duration(i) * time.Minute), ExitCode: i}
		if err := f.AddRun(r); err != nil {
			t.Fatal(err)
		}
	}
	runs, err := f.Runs("m1")
	if err != nil {
		t.Fatal(err)
	}
	if len(runs) != 2 || runs[0].ExitCode != 2 || runs[1].ExitCode != 0 {
		t.Fatalf("Runs(m1) = %+v; want exit codes 2 then 0", runs)
	}
}

func TestHistoryKeepsTheNewestMaxRuns(t *testing.T) {
	f, _ := openTemp(t)
	const max = 10
	f.maxRuns = max
	for i := range max + 5 {
		if err := f.AddRun(Run{MachineID: "m1", ExitCode: i}); err != nil {
			t.Fatal(err)
		}
	}
	runs, err := f.Runs("m1")
	if err != nil {
		t.Fatal(err)
	}
	if len(runs) != max || runs[0].ExitCode != max+4 || runs[len(runs)-1].ExitCode != 5 {
		t.Fatalf("history holds %d Runs from %d to %d; want %d from %d to 5",
			len(runs), runs[0].ExitCode, runs[len(runs)-1].ExitCode, max, max+4)
	}
}

func TestAFileOfAnotherVersionOrBrokenIsRefused(t *testing.T) {
	for name, content := range map[string]string{
		"other version": `{"version": 2, "machines": []}`,
		"broken":        `{"version": 1, "machines": [`,
	} {
		t.Run(name, func(t *testing.T) {
			f, dir := openTemp(t)
			if err := os.WriteFile(filepath.Join(dir, machinesFile), []byte(content), fileMode); err != nil {
				t.Fatal(err)
			}
			if _, err := f.Machines(); err == nil {
				t.Fatal("Machines() read the file")
			}
			if err := f.PutMachine(exampleMachine()); err == nil {
				t.Fatal("PutMachine replaced a file it cannot read")
			}
		})
	}
}

func TestOpenFilesNeedsADirectory(t *testing.T) {
	file := filepath.Join(t.TempDir(), "file")
	if err := os.WriteFile(file, nil, fileMode); err != nil {
		t.Fatal(err)
	}
	if _, err := OpenFiles(file); err == nil {
		t.Fatal("OpenFiles accepted a file")
	}
	if _, err := OpenFiles(filepath.Join(t.TempDir(), "missing")); err == nil {
		t.Fatal("OpenFiles accepted a missing directory")
	}
}

func TestUpdateRunEndsAnOpenRun(t *testing.T) {
	f, _ := openTemp(t)
	open := Run{ID: "r1", MachineID: "m1", ActionID: "a", ExitCode: -1, Open: true}
	if err := f.AddRun(open); err != nil {
		t.Fatal(err)
	}
	ended := open
	ended.Open, ended.ExitCode, ended.Duration = false, 3, time.Second
	if err := f.UpdateRun(ended); err != nil {
		t.Fatal(err)
	}
	runs, _ := f.Runs("m1")
	if len(runs) != 1 || runs[0].Open || runs[0].ExitCode != 3 || runs[0].Duration != time.Second {
		t.Fatalf("Runs = %+v; want one ended Run with exit 3", runs)
	}
	if err := f.UpdateRun(Run{ID: "gone", MachineID: "m1"}); !errors.Is(err, ErrRunNotFound) {
		t.Errorf("UpdateRun of an unknown id = %v; want ErrRunNotFound", err)
	}
}

func TestCloseOpenRunsEndsOnlyOpenOnes(t *testing.T) {
	f, dir := openTemp(t)
	for _, r := range []Run{
		{ID: "r1", MachineID: "m1", ExitCode: 0},
		{ID: "r2", MachineID: "m1", ExitCode: -1, Open: true},
	} {
		if err := f.AddRun(r); err != nil {
			t.Fatal(err)
		}
	}
	n, err := f.CloseOpenRuns("ended with the app")
	if err != nil || n != 1 {
		t.Fatalf("CloseOpenRuns = %d, %v; want 1", n, err)
	}
	runs, _ := f.Runs("m1")
	if runs[0].Open || runs[0].Fault != "ended with the app" || runs[1].Fault != "" {
		t.Fatalf("Runs = %+v", runs)
	}
	info, _ := os.Stat(filepath.Join(dir, historyFile))
	if n, err := f.CloseOpenRuns("again"); err != nil || n != 0 {
		t.Fatalf("second CloseOpenRuns = %d, %v; want 0", n, err)
	}
	if again, _ := os.Stat(filepath.Join(dir, historyFile)); !again.ModTime().Equal(info.ModTime()) {
		t.Error("CloseOpenRuns with no open Run rewrote the history")
	}
}
