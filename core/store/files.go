package store

import (
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"slices"
	"sync"
)

// MaxRuns is how many Runs the history keeps, over all Machines.
const MaxRuns = 1000

const (
	machinesFile = "machines.json"
	historyFile  = "history.json"
	fileVersion  = 1
	fileMode     = 0o600
)

// Files is a Store in two JSON files in one directory, the app's private
// directory on the phone. Each write replaces a whole file through a
// temporary file and a rename, so a crash leaves the old file or the new one,
// never a part of either.
type Files struct {
	dir     string
	maxRuns int
	mu      sync.Mutex
}

type machinesDoc struct {
	Version  int       `json:"version"`
	Machines []Machine `json:"machines"`
}

type historyDoc struct {
	Version int   `json:"version"`
	Runs    []Run `json:"runs"` // the oldest first
}

// OpenFiles returns the Store in dir, which must exist. It reads nothing yet:
// a missing file is an empty store.
func OpenFiles(dir string) (*Files, error) {
	info, err := os.Stat(dir)
	if err != nil {
		return nil, err
	}
	if !info.IsDir() {
		return nil, fmt.Errorf("%s is not a directory", dir)
	}
	return &Files{dir: dir, maxRuns: MaxRuns}, nil
}

func (f *Files) Machines() ([]Machine, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	doc, err := f.readMachines()
	return doc.Machines, err
}

func (f *Files) Machine(id string) (Machine, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	doc, err := f.readMachines()
	if err != nil {
		return Machine{}, err
	}
	i := slices.IndexFunc(doc.Machines, func(m Machine) bool { return m.ID == id })
	if i < 0 {
		return Machine{}, fmt.Errorf("%w: %s", ErrNotFound, id)
	}
	return doc.Machines[i], nil
}

func (f *Files) PutMachine(m Machine) error {
	if m.ID == "" {
		return errors.New("a machine needs an id")
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	doc, err := f.readMachines()
	if err != nil {
		return err
	}
	if i := slices.IndexFunc(doc.Machines, func(x Machine) bool { return x.ID == m.ID }); i >= 0 {
		doc.Machines[i] = m
	} else {
		doc.Machines = append(doc.Machines, m)
	}
	return f.write(machinesFile, doc)
}

func (f *Files) DeleteMachine(id string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	doc, err := f.readMachines()
	if err != nil {
		return err
	}
	before := len(doc.Machines)
	doc.Machines = slices.DeleteFunc(doc.Machines, func(m Machine) bool { return m.ID == id })
	if len(doc.Machines) == before {
		return fmt.Errorf("%w: %s", ErrNotFound, id)
	}
	return f.write(machinesFile, doc)
}

func (f *Files) AddRun(r Run) error {
	return f.editHistory(func(doc *historyDoc) (bool, error) {
		doc.Runs = append(doc.Runs, r)
		if over := len(doc.Runs) - f.maxRuns; over > 0 {
			doc.Runs = slices.Delete(doc.Runs, 0, over)
		}
		return true, nil
	})
}

func (f *Files) UpdateRun(r Run) error {
	return f.editHistory(func(doc *historyDoc) (bool, error) {
		i := slices.IndexFunc(doc.Runs, func(x Run) bool { return x.ID == r.ID })
		if r.ID == "" || i < 0 {
			return false, fmt.Errorf("%w: %q", ErrRunNotFound, r.ID)
		}
		doc.Runs[i] = r
		return true, nil
	})
}

func (f *Files) CloseOpenRuns(fault string) (int, error) {
	closed := 0
	err := f.editHistory(func(doc *historyDoc) (bool, error) {
		for i := range doc.Runs {
			if doc.Runs[i].Open {
				doc.Runs[i].Open = false
				doc.Runs[i].Fault = fault
				closed++
			}
		}
		return closed > 0, nil
	})
	if err != nil {
		return 0, err
	}
	return closed, nil
}

// editHistory reads the history, changes it and writes it back when change
// reports a change.
func (f *Files) editHistory(change func(*historyDoc) (bool, error)) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	doc := historyDoc{Version: fileVersion}
	if err := f.read(historyFile, &doc); err != nil {
		return err
	}
	changed, err := change(&doc)
	if err != nil || !changed {
		return err
	}
	return f.write(historyFile, doc)
}

func (f *Files) Runs(machineID string) ([]Run, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	doc := historyDoc{Version: fileVersion}
	if err := f.read(historyFile, &doc); err != nil {
		return nil, err
	}
	var runs []Run
	for _, r := range slices.Backward(doc.Runs) {
		if r.MachineID == machineID {
			runs = append(runs, r)
		}
	}
	return runs, nil
}

func (f *Files) readMachines() (machinesDoc, error) {
	doc := machinesDoc{Version: fileVersion}
	err := f.read(machinesFile, &doc)
	return doc, err
}

// read decodes a file into doc; a missing file leaves doc as it is. A file of
// another version is refused rather than read wrongly.
func (f *Files) read(name string, doc any) error {
	data, err := os.ReadFile(filepath.Join(f.dir, name))
	if errors.Is(err, fs.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	var head struct {
		Version int `json:"version"`
	}
	if err := json.Unmarshal(data, &head); err != nil {
		return fmt.Errorf("%s: %w", name, err)
	}
	if head.Version != fileVersion {
		return fmt.Errorf("%s: version %d, this build reads %d", name, head.Version, fileVersion)
	}
	if err := json.Unmarshal(data, doc); err != nil {
		return fmt.Errorf("%s: %w", name, err)
	}
	return nil
}

// write replaces a file with doc through a synced temporary file and a rename.
func (f *Files) write(name string, doc any) error {
	data, err := json.MarshalIndent(doc, "", "  ")
	if err != nil {
		return err
	}
	tmp, err := os.CreateTemp(f.dir, name+".*.tmp")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name()) // fails harmlessly after the rename
	if err := tmp.Chmod(fileMode); err != nil {
		tmp.Close()
		return err
	}
	if _, err := tmp.Write(append(data, '\n')); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmp.Name(), filepath.Join(f.dir, name))
}
