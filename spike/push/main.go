// Command push is the laptop's side of the push spike: it sends numbered
// pushes over FCM HTTP v1, closes the app on the phone before each one, and
// joins its own log with the app's.
//
//	push clock                          the phone's clock against the laptop's
//	push id                             takes the app's installation id from the phone
//	push close -state swiped            closes the app and proves it, with no push
//	push trial -state swiped -count 10  closes the app, proves it, sends; for each push
//	push series -state asleep -start 1h -gap 5m -count 10 -exit
//	                                    sends with no adb; the app ends its own process after each push
//	push report                         the table of all pushes
//
// Its files are in ~/.local/state/pult-push. It reads the service account only
// through GOOGLE_APPLICATION_CREDENTIALS and prints no id.
package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

func main() {
	if err := run(os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, "push:", err)
		os.Exit(1)
	}
}

func run(args []string) error {
	if len(args) == 0 {
		return errors.New("usage: push clock | id | close | trial | series | report")
	}
	dir, err := stateDir()
	if err != nil {
		return err
	}
	device := newPhone()
	switch args[0] {
	case "clock":
		offset, trip, err := device.clockOffset()
		if err == nil {
			fmt.Printf("phone minus laptop: %v (round trip %v)\n", offset.Round(time.Millisecond), trip.Round(time.Millisecond))
		}
		return err
	case "id":
		return takeID(device, dir)
	case "close":
		p, err := parsePlan(args[0], args[1:])
		if err != nil {
			return err
		}
		proof, err := (&series{plan: p, device: device}).close()
		fmt.Printf("%+v\n", proof)
		return err
	case "trial", "series":
		return sendMany(args[0], args[1:], device, dir)
	case "report":
		return report(device, dir)
	}
	return fmt.Errorf("no command %q", args[0])
}

func takeID(device *phone, dir string) error {
	id, err := device.appFile("push-id")
	if err != nil || id == "" {
		return errors.New("the app has no installation id yet; open it with a network")
	}
	fmt.Println("the installation id is saved")
	return os.WriteFile(filepath.Join(dir, idFile), []byte(id), 0o600)
}

func report(device *phone, dir string) error {
	log, err := device.appFile("push-log.jsonl")
	if err != nil {
		fmt.Fprintln(os.Stderr, "push: no phone; the report uses the last copy of its log")
	} else if err := os.WriteFile(filepath.Join(dir, phoneFile), []byte(log), 0o600); err != nil {
		return err
	}
	sent, err := readRecords[sentRecord](filepath.Join(dir, sentFile))
	if err != nil {
		return err
	}
	received, err := readRecords[phoneRecord](filepath.Join(dir, phoneFile))
	if err != nil {
		return err
	}
	return writeReport(os.Stdout, summarize(sent, received))
}

// plan is one series of pushes with the same state and settings.
type plan struct {
	state, settings, form, channel string
	count                          int
	start, gap, settle, wait       time.Duration
	exit                           bool
}

func parsePlan(command string, args []string) (plan, error) {
	var p plan
	flags := flag.NewFlagSet(command, flag.ContinueOnError)
	flags.StringVar(&p.state, "state", "", "the closed state: swiped, cleared, or a name for a series")
	flags.StringVar(&p.settings, "settings", "fresh", "the phone's settings, for the table")
	flags.StringVar(&p.form, "form", formData, "data, notification or remote")
	flags.StringVar(&p.channel, "channel", "push_alarm", "push_alarm, push_normal or push_bypass")
	flags.IntVar(&p.count, "count", 1, "how many pushes")
	flags.DurationVar(&p.start, "start", 0, "wait before the first push (series)")
	flags.DurationVar(&p.gap, "gap", time.Minute, "wait between two pushes (series)")
	flags.DurationVar(&p.settle, "settle", 10*time.Second, "wait between the close and the push (trial)")
	flags.DurationVar(&p.wait, "wait", time.Minute, "how long to wait for a push (trial)")
	flags.BoolVar(&p.exit, "exit", false, "the app ends its own process after the push")
	if err := flags.Parse(args); err != nil {
		return p, err
	}
	if p.state == "" {
		return p, errors.New("-state is needed")
	}
	if command != "series" && p.state != "swiped" && p.state != "cleared" {
		return p, errors.New("a trial closes the app itself: -state swiped or cleared")
	}
	return p, nil
}

func sendMany(command string, args []string, device *phone, dir string) error {
	p, err := parsePlan(command, args)
	if err != nil {
		return err
	}
	id, err := os.ReadFile(filepath.Join(dir, idFile))
	if err != nil {
		return errors.New("no installation id: run push id first")
	}
	ctx := context.Background()
	fcm, err := newSender(ctx, strings.TrimSpace(string(id)))
	if err != nil {
		return err
	}
	if err := fcm.warmUp(); err != nil {
		return err
	}
	offset, _, err := device.clockOffset()
	if err != nil {
		return fmt.Errorf("the phone's clock is needed before a series: %w", err)
	}
	s := &series{plan: p, device: device, fcm: fcm, log: filepath.Join(dir, sentFile), offset: offset}
	if command == "trial" {
		return s.trial(ctx)
	}
	return s.blind(ctx)
}

type series struct {
	plan
	device *phone
	fcm    *sender
	log    string
	offset time.Duration
}

// blind sends with no adb, for a phone that sleeps.
func (s *series) blind(ctx context.Context) error {
	fmt.Printf("first push at %s; disconnect adb and the charger now\n", time.Now().Add(s.start).Format("15:04:05"))
	time.Sleep(s.start)
	for i := range s.count {
		if i > 0 {
			time.Sleep(s.gap)
		}
		record, err := s.sendOne(ctx, nil)
		if err != nil {
			return err
		}
		if err := s.keep(record); err != nil {
			return err
		}
	}
	return nil
}

// trial closes the app before each push and proves it.
func (s *series) trial(ctx context.Context) error {
	for range s.count {
		proof, err := s.close()
		if err != nil {
			return err
		}
		record, err := s.sendOne(ctx, &proof)
		if err != nil {
			return err
		}
		if record.Error == "" {
			if err := s.watch(&record); err != nil {
				return err
			}
		}
		if err := s.keep(record); err != nil {
			return err
		}
	}
	return nil
}

// close opens the app, closes it as the state says, and returns the proof. It fails when the app still runs.
func (s *series) close() (closedProof, error) {
	var none closedProof
	locked, err := s.device.locked()
	if err != nil {
		return none, err
	}
	if locked {
		return none, errors.New("the phone is locked or its screen is off: unlock it")
	}
	if err := s.device.open(); err != nil {
		return none, err
	}
	before, err := s.device.closed()
	if err != nil {
		return none, err
	}
	if before.Pid == "" {
		return none, errors.New("the app did not start")
	}
	closeApp := s.device.swipeAway
	if s.state == "cleared" {
		closeApp = s.device.clearAll
	}
	if err := closeApp(); err != nil {
		return none, err
	}
	time.Sleep(s.settle)
	proof, err := s.device.closed()
	if err != nil {
		return none, err
	}
	if proof.Pid != "" || proof.ExitTime == before.ExitTime {
		return none, fmt.Errorf("the app is not proven closed: %+v", proof)
	}
	return proof, nil
}

func (s *series) sendOne(ctx context.Context, proof *closedProof) (sentRecord, error) {
	sent, err := readRecords[sentRecord](s.log)
	if err != nil {
		return sentRecord{}, err
	}
	p := push{
		ID: strconv.Itoa(nextID(sent)), Form: s.form, Channel: s.channel, Exit: s.exit,
		TTL: time.Hour, SentAt: time.Now(),
	}
	record := sentRecord{
		ID: p.ID, State: s.state, Settings: s.settings, Form: p.Form, Channel: p.Channel,
		SentAt: p.SentAt.UnixMilli(), OffsetMs: s.offset.Milliseconds(), Closed: proof,
	}
	if err := s.fcm.send(ctx, p); err != nil {
		record.Error = err.Error()
	}
	record.TookMs = time.Since(p.SentAt).Milliseconds()
	return record, nil
}

// watch waits until the phone has handled the push, or the notification is there for a form that does not start the app.
func (s *series) watch(record *sentRecord) error {
	end := time.Now().Add(s.wait)
	for time.Now().Before(end) {
		time.Sleep(time.Second)
		log, err := s.device.shell("run-as " + appPackage + " grep -c '\"event\":\"handled\".*\"id\":\"" + record.ID + "\"' files/push-log.jsonl")
		if err != nil {
			return err
		}
		if log != "" && log != "0" {
			break
		}
		posted, err := s.device.posted(record.ID)
		if err != nil {
			return err
		}
		if posted && record.PostedAt == 0 && s.form != formData {
			record.PostedAt = time.Now().Add(s.offset).UnixMilli()
			break
		}
	}
	alerted, err := s.device.alerts(record.ID)
	record.Alerted = alerted
	return err
}

func (s *series) keep(record sentRecord) error {
	proof := ""
	if record.Closed != nil {
		proof = fmt.Sprintf(" closed by %q, stopped=%s", record.Closed.Description, record.Closed.Stopped)
	}
	fmt.Printf("%s push %s %s/%s%s error=%q alert=%q\n", time.Now().Format("15:04:05"), record.ID, record.State, record.Form,
		proof, record.Error, record.Alerted)
	return appendRecord(s.log, record)
}
