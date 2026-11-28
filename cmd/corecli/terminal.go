package main

import (
	"errors"
	"io"
	"os"
	"os/signal"
	"syscall"

	"github.com/stevetosak/pult/core/remote"
	"golang.org/x/term"
)

// fallbackSize is the terminal size when the local one cannot be read.
var fallbackSize = remote.Size{Rows: 24, Cols: 80}

// terminal is a terminal Run or a shell.
type terminal interface {
	io.Writer
	Resize(remote.Size) error
	Wait() (int, error)
	Close() error
}

// runInTerminal starts a terminal at the local terminal's size, puts the
// local terminal in raw mode, so that every key (Ctrl-C too) reaches the
// Machine, and passes on each window change until the process ends.
func runInTerminal(start func(remote.Size, io.Writer) (terminal, error)) (int, error) {
	fd := int(os.Stdin.Fd())
	if !term.IsTerminal(fd) {
		return 0, errors.New("this needs a terminal (through adb: adb shell -t)")
	}
	// The login runs before raw mode, so its banners print as usual and
	// Ctrl-C still ends a held login.
	t, err := start(localSize(fd), os.Stdout)
	if err != nil {
		return 0, err
	}
	saved, err := term.MakeRaw(fd)
	if err != nil {
		t.Close()
		return 0, err
	}
	defer term.Restore(fd, saved)

	resizes := make(chan os.Signal, 1)
	signal.Notify(resizes, syscall.SIGWINCH)
	defer signal.Stop(resizes)
	ended := make(chan struct{})
	defer close(ended)
	go func() {
		for {
			select {
			case <-ended:
				return
			case <-resizes:
				t.Resize(localSize(fd))
			}
		}
	}()
	// The copy stays blocked on stdin after the process ends; corecli exits
	// then.
	go io.Copy(t, os.Stdin)
	return t.Wait()
}

func localSize(fd int) remote.Size {
	cols, rows, err := term.GetSize(fd)
	if err != nil || rows <= 0 || cols <= 0 {
		return fallbackSize
	}
	return remote.Size{Rows: rows, Cols: cols}
}
