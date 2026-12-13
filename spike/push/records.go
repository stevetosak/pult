package main

import (
	"bufio"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"strconv"
)

// The spike's files on the laptop, outside every repository.
const (
	sentFile  = "sent.jsonl"
	phoneFile = "phone.jsonl"
	idFile    = "installation-id"
)

func stateDir() (string, error) {
	home, err := os.UserHomeDir()
	if err != nil {
		return "", err
	}
	dir := filepath.Join(home, ".local", "state", "pult-push")
	return dir, os.MkdirAll(dir, 0o700)
}

// closedProof is what adb showed of the app right before a push.
type closedProof struct {
	Pid         string `json:"pid"`
	Stopped     string `json:"stopped"`
	ExitTime    string `json:"exitTime"`
	ExitReason  string `json:"exitReason"`
	Description string `json:"description"`
}

// sentRecord is one push in the sender's log.
type sentRecord struct {
	ID       string `json:"id"`
	State    string `json:"state"`
	Settings string `json:"settings"`
	Form     string `json:"form"`
	Channel  string `json:"channel"`
	SentAt   int64  `json:"sentAt"`
	TookMs   int64  `json:"tookMs"`
	Error    string `json:"error,omitempty"`
	// OffsetMs is the phone's clock minus the laptop's, measured before the series.
	OffsetMs int64        `json:"offsetMs"`
	Closed   *closedProof `json:"closed,omitempty"`
	// Alerted is what the phone's event log said of the sound, when adb was connected.
	Alerted string `json:"alerted,omitempty"`
	// PostedAt is the notification's post time as adb read it, for a form that does not start the app.
	PostedAt int64 `json:"postedAt,omitempty"`
}

// phoneRecord is one line of the app's log; each event fills its own fields.
type phoneRecord struct {
	Event            string `json:"event"`
	ID               string `json:"id"`
	ReceivedAt       int64  `json:"receivedAt"`
	FcmSentAt        int64  `json:"fcmSentAt"`
	Priority         int    `json:"priority"`
	OriginalPriority int    `json:"originalPriority"`
	ProcessStart     int64  `json:"processStart"`
	Pid              int    `json:"pid"`
	Sleep            struct {
		Interactive bool `json:"interactive"`
		DeepIdle    bool `json:"deepIdle"`
		LightIdle   bool `json:"lightIdle"`
	} `json:"sleep"`
	Shown   bool   `json:"shown"`
	ShownAt *int64 `json:"shownAt"`
	Receipt struct {
		Status int    `json:"status"`
		Error  string `json:"error"`
		TookMs int64  `json:"tookMs"`
	} `json:"receipt"`
}

// startedBy says if the push started the app's process: the process is younger than the push, on the phone's clock.
func (r phoneRecord) startedBy(s sentRecord) bool {
	return r.ProcessStart > s.SentAt+s.OffsetMs
}

func readRecords[T any](path string) ([]T, error) {
	f, err := os.Open(path)
	if errors.Is(err, fs.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	defer f.Close()
	return decodeRecords[T](f)
}

func decodeRecords[T any](r io.Reader) ([]T, error) {
	var records []T
	lines := bufio.NewScanner(r)
	lines.Buffer(nil, 1<<20)
	for lines.Scan() {
		if len(lines.Bytes()) == 0 {
			continue
		}
		var record T
		if err := json.Unmarshal(lines.Bytes(), &record); err != nil {
			return nil, err
		}
		records = append(records, record)
	}
	return records, lines.Err()
}

func appendRecord(path string, record any) error {
	line, err := json.Marshal(record)
	if err != nil {
		return err
	}
	f, err := os.OpenFile(path, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o600)
	if err != nil {
		return err
	}
	_, err = f.Write(append(line, '\n'))
	return errors.Join(err, f.Close())
}

// nextID numbers the pushes over all series, so an id is used once.
func nextID(sent []sentRecord) int {
	last := 0
	for _, r := range sent {
		if n, err := strconv.Atoi(r.ID); err == nil {
			last = max(last, n)
		}
	}
	return last + 1
}
