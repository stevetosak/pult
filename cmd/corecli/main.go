// Command corecli is a test client of the Core: it does from a shell what the
// app does from its screens, so that the Core can be tried on the phone
// without the app (through adb) and a fault can be found apart from the app.
// It is built for the phone and is never installed on a Machine.
package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/stevetosak/pult/action"
	"github.com/stevetosak/pult/core"
	"github.com/stevetosak/pult/core/remote"
	"github.com/stevetosak/pult/core/store"
)

const usage = `usage: corecli -dir <state directory> <command>

  machine add <name> <address> <user>   add a Machine (port 22 when none)
  machine list                          list the Machines
  pin <machine> [<fingerprint>]         show the host key; with its
                                        fingerprint, pin it
  actions <machine>                     list the Actions and their pin state
  confirm <machine> <action-id>         show an Action and confirm its pin
  run <machine> <action-id> [<name>=<value>]...
                                        run an Action
  shell <machine>                       open the login shell
  history <machine>                     list the Runs, the newest first

A Machine is named by its name or its id.
`

const (
	exitFault = 1
	exitUsage = 2
)

// errUsage is a command line that corecli does not know.
var errUsage = errors.New("usage")

func main() {
	os.Exit(corecli(os.Args[1:]))
}

func corecli(args []string) int {
	flags := flag.NewFlagSet("corecli", flag.ContinueOnError)
	dir := flags.String("dir", "", "the state directory (made if missing)")
	flags.Usage = func() { fmt.Fprint(os.Stderr, usage) }
	if err := flags.Parse(args); err != nil {
		return exitUsage
	}
	if *dir == "" || flags.NArg() == 0 {
		fmt.Fprint(os.Stderr, usage)
		return exitUsage
	}
	if err := os.MkdirAll(*dir, 0o700); err != nil {
		fmt.Fprintln(os.Stderr, "corecli:", err)
		return exitFault
	}
	c, err := core.Open(core.Config{Dir: *dir, Events: bannerPrinter{}})
	if err != nil {
		fmt.Fprintln(os.Stderr, "corecli:", err)
		return exitFault
	}
	defer c.Close()

	// The first Ctrl-C ends a held login or stops an output Run. A terminal
	// Run is in raw mode, where Ctrl-C reaches the Machine instead.
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	code, err := dispatch(ctx, &cli{core: c}, flags.Args())
	switch {
	case errors.Is(err, errUsage):
		fmt.Fprint(os.Stderr, usage)
		return exitUsage
	case err != nil:
		fmt.Fprintln(os.Stderr, "corecli:", err)
		if code == 0 || code == remote.NoExit {
			code = exitFault
		}
	}
	return code
}

type cli struct {
	core *core.Core
}

func dispatch(ctx context.Context, c *cli, args []string) (int, error) {
	name, rest := args[0], args[1:]
	switch {
	case name == "machine" && len(rest) == 4 && rest[0] == "add":
		return 0, c.addMachine(rest[1], rest[2], rest[3])
	case name == "machine" && len(rest) == 1 && rest[0] == "list":
		return 0, c.listMachines()
	case name == "pin" && (len(rest) == 1 || len(rest) == 2):
		return 0, c.pin(ctx, rest[0], rest[1:])
	case name == "actions" && len(rest) == 1:
		return 0, c.actions(ctx, rest[0])
	case name == "confirm" && len(rest) == 2:
		return 0, c.confirm(ctx, rest[0], rest[1])
	case name == "run" && len(rest) >= 2:
		return c.run(ctx, rest[0], rest[1], rest[2:])
	case name == "shell" && len(rest) == 1:
		return c.shell(ctx, rest[0])
	case name == "history" && len(rest) == 1:
		return 0, c.history(rest[0])
	}
	return 0, errUsage
}

// machine finds a Machine by its id or its name.
func (c *cli) machine(ref string) (store.Machine, error) {
	machines, err := c.core.Machines()
	if err != nil {
		return store.Machine{}, err
	}
	var found []store.Machine
	for _, m := range machines {
		if m.ID == ref {
			return m, nil
		}
		if m.Name == ref {
			found = append(found, m)
		}
	}
	switch len(found) {
	case 0:
		return store.Machine{}, fmt.Errorf("no Machine %q", ref)
	case 1:
		return found[0], nil
	}
	return store.Machine{}, fmt.Errorf("%d Machines are named %q: use the id", len(found), ref)
}

func (c *cli) addMachine(name, address, user string) error {
	m, err := c.core.AddMachine(name, address, user)
	if err != nil {
		return err
	}
	fmt.Printf("added %s (%s) at %s; next: corecli pin %s\n", m.Name, m.ID, m.Address, m.Name)
	return nil
}

func (c *cli) listMachines() error {
	machines, err := c.core.Machines()
	if err != nil {
		return err
	}
	for _, m := range machines {
		pin := "no host key pin"
		if m.HostKey != nil {
			key, err := remote.ParseHostKey(m.HostKey.Algorithm, m.HostKey.Key)
			if err != nil {
				return err
			}
			pin = key.String()
		}
		fmt.Printf("%s  %-12s %s@%s  %s\n", m.ID, m.Name, m.User, m.Address, pin)
	}
	return nil
}

// pin shows the key the Machine offers; given the fingerprint the Operator
// read on the Machine itself, it connects again and pins the key if it shows
// the same one.
func (c *cli) pin(ctx context.Context, ref string, fingerprint []string) error {
	m, err := c.machine(ref)
	if err != nil {
		return err
	}
	err = c.core.Connect(ctx, m.ID)
	var unpinned *remote.UnpinnedError
	switch {
	case err == nil:
		return errors.New("the host key is pinned already")
	case !errors.As(err, &unpinned):
		return err
	}
	if len(fingerprint) == 0 {
		fmt.Printf("the Machine shows %s\ncompare it on the Machine, then: corecli pin %s <fingerprint>\n", unpinned.Key, ref)
		return nil
	}
	if fingerprint[0] != unpinned.Key.Fingerprint() {
		return fmt.Errorf("the Machine shows %s, not %s: nothing pinned", unpinned.Key.Fingerprint(), fingerprint[0])
	}
	if err := c.core.PinHostKey(m.ID, unpinned.Key); err != nil {
		return err
	}
	fmt.Println("pinned", unpinned.Key)
	return nil
}

func (c *cli) actions(ctx context.Context, ref string) error {
	m, err := c.machine(ref)
	if err != nil {
		return err
	}
	actions, err := c.core.Actions(ctx, m.ID)
	if err != nil {
		return err
	}
	for _, a := range actions {
		fmt.Printf("%-20s %-10s %-9s %s\n", a.Action.ID, a.State, a.Action.EffectiveKind(), a.Action.Title)
	}
	return nil
}

func (c *cli) confirm(ctx context.Context, ref, id string) error {
	m, a, err := c.action(ctx, ref, id)
	if err != nil {
		return err
	}
	shown, err := json.MarshalIndent(a.Action, "", "  ")
	if err != nil {
		return err
	}
	fmt.Printf("%s\n", shown)
	if err := c.core.ConfirmAction(m.ID, a.Action); err != nil {
		return err
	}
	fmt.Println("confirmed", a.Pin)
	return nil
}

// action finds an Action as the Machine lists it now.
func (c *cli) action(ctx context.Context, ref, id string) (store.Machine, core.MachineAction, error) {
	m, err := c.machine(ref)
	if err != nil {
		return store.Machine{}, core.MachineAction{}, err
	}
	actions, err := c.core.Actions(ctx, m.ID)
	if err != nil {
		return store.Machine{}, core.MachineAction{}, err
	}
	for _, a := range actions {
		if a.Action.ID == id {
			return m, a, nil
		}
	}
	return store.Machine{}, core.MachineAction{}, fmt.Errorf("%s lists no Action %q", m.Name, id)
}

func (c *cli) run(ctx context.Context, ref, id string, pairs []string) (int, error) {
	values, err := parseValues(pairs)
	if err != nil {
		return 0, err
	}
	m, a, err := c.action(ctx, ref, id)
	if err != nil {
		return 0, err
	}
	if a.Action.EffectiveKind() == action.KindTerminal {
		return runInTerminal(func(size remote.Size, output io.Writer) (terminal, error) {
			return c.core.StartTerminalRun(ctx, m.ID, a.Action, values, size, output)
		})
	}
	return c.core.Run(ctx, m.ID, a.Action, values, core.RunOutput{Stdout: os.Stdout, Stderr: os.Stderr})
}

func (c *cli) shell(ctx context.Context, ref string) (int, error) {
	m, err := c.machine(ref)
	if err != nil {
		return 0, err
	}
	return runInTerminal(func(size remote.Size, output io.Writer) (terminal, error) {
		return c.core.Shell(ctx, m.ID, size, output)
	})
}

func (c *cli) history(ref string) error {
	m, err := c.machine(ref)
	if err != nil {
		return err
	}
	runs, err := c.core.History(m.ID)
	if err != nil {
		return err
	}
	for _, r := range runs {
		end := fmt.Sprintf("exit %d", r.ExitCode)
		switch {
		case r.Open:
			end = "running"
		case r.Fault != "":
			end += ", " + r.Fault
		}
		fmt.Printf("%s  %-20s %-8s %s  %v\n", r.Start.Local().Format(time.DateTime), r.ActionID,
			r.Duration.Round(time.Millisecond), end, r.Params)
	}
	return nil
}

// parseValues reads name=value pairs; a value may hold any character but the
// first "=" ends the name.
func parseValues(pairs []string) (map[string]string, error) {
	values := map[string]string{}
	for _, pair := range pairs {
		name, value, ok := strings.Cut(pair, "=")
		if !ok || name == "" {
			return nil, fmt.Errorf("%q is not <name>=<value>", pair)
		}
		if _, twice := values[name]; twice {
			return nil, fmt.Errorf("%s is given twice", name)
		}
		values[name] = value
	}
	return values, nil
}

// bannerPrinter shows each banner as it arrives, for example the URL of a
// Tailscale SSH check to open in a browser.
type bannerPrinter struct{}

func (bannerPrinter) Banner(machineID, text string) {
	fmt.Fprintf(os.Stderr, "-- banner from %s --\n%s\n", machineID, strings.TrimRight(text, "\n"))
}
