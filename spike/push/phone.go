package main

import (
	"context"
	"encoding/xml"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

const (
	appPackage  = "net.tosak.pult.debug"
	appActivity = appPackage + "/net.tosak.pult.push.PushSpikeActivity"
	appLabel    = "Pult push"
)

// phone drives the phone and reads it through adb.
type phone struct {
	adb string
}

func newPhone() *phone {
	if path := os.Getenv("ADB"); path != "" {
		return &phone{adb: path}
	}
	home, _ := os.UserHomeDir()
	return &phone{adb: filepath.Join(home, "Android", "Sdk", "platform-tools", "adb")}
}

func (p *phone) shell(command string) (string, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	out, err := exec.CommandContext(ctx, p.adb, "shell", command).Output()
	var exit *exec.ExitError
	if errors.As(err, &exit) && len(exit.Stderr) == 0 {
		// The command on the phone ended with a code, as grep and pidof do for no match.
		err = nil
	}
	return strings.TrimSpace(string(out)), err
}

// clockOffset is the phone's clock minus the laptop's. It takes the reading with the shortest round trip.
func (p *phone) clockOffset() (offset, roundTrip time.Duration, err error) {
	roundTrip = time.Hour
	for range 8 {
		before := time.Now()
		out, err := p.shell("date +%s.%N")
		after := time.Now()
		if err != nil {
			return 0, 0, err
		}
		seconds, err := strconv.ParseFloat(out, 64)
		if err != nil {
			return 0, 0, fmt.Errorf("the phone's clock: %q", out)
		}
		if trip := after.Sub(before); trip < roundTrip {
			roundTrip = trip
			offset = time.UnixMicro(int64(seconds * 1e6)).Sub(before.Add(trip / 2))
		}
	}
	return offset, roundTrip, nil
}

// appFile reads a file of the app's own folder.
func (p *phone) appFile(name string) (string, error) {
	return p.shell("run-as " + appPackage + " cat files/" + name)
}

func (p *phone) locked() (bool, error) {
	out, err := p.shell("dumpsys window | grep -E 'mDreamingLockscreen|isKeyguardShowing|mShowingLockscreen'; dumpsys power | grep mWakefulness=")
	return strings.Contains(out, "mDreamingLockscreen=true") || strings.Contains(out, "isKeyguardShowing=true") ||
		!strings.Contains(out, "mWakefulness=Awake"), err
}

var (
	exitLine    = regexp.MustCompile(`timestamp=(\S+ \S+)`)
	reasonLine  = regexp.MustCompile(`reason=(\d+ \([^)]*\))`)
	describe    = regexp.MustCompile(`description=(.*?)(?: state=| trace=|$)`)
	stoppedFlag = regexp.MustCompile(`\bstopped=(\w+)`)
)

// closed reads the proof that the app is closed: no process, the last exit, and the stopped flag.
func (p *phone) closed() (closedProof, error) {
	var proof closedProof
	pid, err := p.shell("pidof " + appPackage)
	if err != nil {
		return proof, err
	}
	proof.Pid = pid
	exits, err := p.shell("dumpsys activity exit-info " + appPackage + " | grep -m1 -A8 'ApplicationExitInfo #0'")
	if err != nil {
		return proof, err
	}
	exits = strings.ReplaceAll(exits, "\n", " ")
	proof.ExitTime = firstGroup(exitLine, exits)
	proof.ExitReason = firstGroup(reasonLine, exits)
	proof.Description = strings.TrimSpace(firstGroup(describe, exits))
	state, err := p.shell("dumpsys package " + appPackage + " | grep -m1 'stopped='")
	proof.Stopped = firstGroup(stoppedFlag, state)
	return proof, err
}

func firstGroup(pattern *regexp.Regexp, text string) string {
	if match := pattern.FindStringSubmatch(text); match != nil {
		return match[1]
	}
	return ""
}

// node is a part of the screen in uiautomator's dump.
type node struct {
	Text        string `xml:"text,attr"`
	Description string `xml:"content-desc,attr"`
	Resource    string `xml:"resource-id,attr"`
	Bounds      string `xml:"bounds,attr"`
	Children    []node `xml:"node"`
}

func (n node) find(match func(node) bool) (node, bool) {
	if match(n) {
		return n, true
	}
	for _, child := range n.Children {
		if found, ok := child.find(match); ok {
			return found, true
		}
	}
	return node{}, false
}

var boundsPattern = regexp.MustCompile(`\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]`)

func (n node) center() (x, y int) {
	var edges [4]int
	for i, text := range boundsPattern.FindStringSubmatch(n.Bounds)[1:] {
		edges[i], _ = strconv.Atoi(text)
	}
	return (edges[0] + edges[2]) / 2, (edges[1] + edges[3]) / 2
}

func (p *phone) screen() (node, error) {
	out, err := p.shell("uiautomator dump /data/local/tmp/ui.xml >/dev/null && cat /data/local/tmp/ui.xml")
	if err != nil {
		return node{}, err
	}
	var root node
	return root, xml.Unmarshal([]byte(out), &root)
}

// open starts the spike's screen, so the app has a process and a card in the recent apps.
func (p *phone) open() error {
	_, err := p.shell("am start -W -n " + appActivity)
	time.Sleep(2 * time.Second)
	return err
}

// recents shows the recent apps.
func (p *phone) recents() (node, error) {
	if _, err := p.shell("input keyevent KEYCODE_HOME; sleep 1; input keyevent KEYCODE_APP_SWITCH; sleep 2"); err != nil {
		return node{}, err
	}
	return p.screen()
}

// swipeAway removes the app's card from the recent apps, as a finger does.
func (p *phone) swipeAway() error {
	screen, err := p.recents()
	if err != nil {
		return err
	}
	card, ok := screen.find(func(n node) bool {
		return strings.Contains(n.Text, appLabel) || strings.Contains(n.Description, appLabel)
	})
	if !ok {
		return errors.New("no card of the app in the recent apps")
	}
	x, y := card.center()
	_, err = p.shell(fmt.Sprintf("input swipe %d %d %d %d 150; sleep 2; input keyevent KEYCODE_HOME", x, y+400, x, max(y-900, 10)))
	return err
}

// clearAll taps the button of the recent apps that clears all of them.
func (p *phone) clearAll() error {
	screen, err := p.recents()
	if err != nil {
		return err
	}
	button, ok := screen.find(func(n node) bool {
		return strings.Contains(strings.ToLower(n.Resource), "clear") || strings.EqualFold(n.Description, "Clear all")
	})
	if !ok {
		return errors.New("no clear button in the recent apps")
	}
	x, y := button.center()
	_, err = p.shell(fmt.Sprintf("input tap %d %d; sleep 3", x, y))
	return err
}

// alerts returns the phone's event log of sounds and vibrations for a push's notification.
func (p *phone) alerts(id string) (string, error) {
	out, err := p.shell("logcat -b events -d -s notification_alert | grep '" + appPackage + "' | grep '|" + id + "|' | tail -1")
	if at := strings.Index(out, "notification_alert"); at >= 0 {
		out = out[at:]
	}
	return out, err
}

// posted says if a notification with the push's tag is in the phone's list.
func (p *phone) posted(id string) (bool, error) {
	out, err := p.shell("dumpsys notification --noredact | grep -c 'pkg=" + appPackage + ".*tag=" + id + " '")
	return out != "" && out != "0", err
}
