package main

import (
	"fmt"
	"io"
	"slices"
	"text/tabwriter"
)

// coldWithinMs: a process that started at most this long before the push was started by it.
const coldWithinMs = 15_000

// row is the result of the pushes that share a state, the settings, a form and a channel.
type row struct {
	key                                         [4]string
	sent, failed, received, shown, cold         int
	doubled, deprioritized, deepIdle, lightIdle int
	receipts                                    int
	delays, receiptTimes                        []int64
}

// summarize joins the sender's log with the phone's by push id.
func summarize(sent []sentRecord, phone []phoneRecord) []*row {
	received := map[string]phoneRecord{}
	handled := map[string]phoneRecord{}
	times := map[string]int{}
	for _, r := range phone {
		switch r.Event {
		case "received":
			times[r.ID]++
			if times[r.ID] == 1 {
				received[r.ID] = r
			}
		case "handled":
			if _, seen := handled[r.ID]; !seen {
				handled[r.ID] = r
			}
		}
	}
	var rows []*row
	byKey := map[[4]string]*row{}
	for _, s := range sent {
		key := [4]string{s.State, s.Settings, s.Form, s.Channel}
		r := byKey[key]
		if r == nil {
			r = &row{key: key}
			byKey[key] = r
			rows = append(rows, r)
		}
		r.add(s, received[s.ID], handled[s.ID], times[s.ID])
	}
	return rows
}

func (r *row) add(s sentRecord, received, handled phoneRecord, times int) {
	r.sent++
	if s.Error != "" {
		r.failed++
		return
	}
	if times == 0 {
		// A form that does not start the app: adb saw the notification or nobody did.
		if s.PostedAt != 0 {
			r.shown++
			r.delays = append(r.delays, s.PostedAt-s.OffsetMs-s.SentAt)
		}
		return
	}
	r.received++
	if times > 1 {
		r.doubled++
	}
	if received.ReceivedAt-received.ProcessStart <= coldWithinMs {
		r.cold++
	}
	if received.Priority != received.OriginalPriority {
		r.deprioritized++
	}
	if received.Sleep.DeepIdle {
		r.deepIdle++
	}
	if received.Sleep.LightIdle {
		r.lightIdle++
	}
	delay := received.ReceivedAt - s.OffsetMs - s.SentAt
	if handled.Shown && handled.ShownAt != nil {
		r.shown++
		delay = *handled.ShownAt - s.OffsetMs - s.SentAt
	}
	r.delays = append(r.delays, delay)
	if handled.Receipt.Status == 204 {
		r.receipts++
		r.receiptTimes = append(r.receiptTimes, handled.Receipt.TookMs)
	}
}

func median(values []int64) int64 {
	if len(values) == 0 {
		return 0
	}
	sorted := slices.Sorted(slices.Values(values))
	middle := len(sorted) / 2
	if len(sorted)%2 == 1 {
		return sorted[middle]
	}
	return (sorted[middle-1] + sorted[middle]) / 2
}

func writeReport(out io.Writer, rows []*row) error {
	w := tabwriter.NewWriter(out, 0, 0, 2, ' ', 0)
	fmt.Fprintln(w, "state\tsettings\tform\tchannel\tsent\treceived\tshown\tcold\tmedian s\tworst s\treceipts\treceipt ms\tdeep\tlight\tlowered\tdoubled\tfailed")
	for _, r := range rows {
		typical, worst := "-", "-"
		if len(r.delays) > 0 {
			typical = fmt.Sprintf("%.1f", float64(median(r.delays))/1000)
			worst = fmt.Sprintf("%.1f", float64(slices.Max(r.delays))/1000)
		}
		fmt.Fprintf(w, "%s\t%s\t%s\t%s\t%d\t%d\t%d\t%d\t%s\t%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\n",
			r.key[0], r.key[1], r.key[2], r.key[3], r.sent, r.received, r.shown, r.cold, typical, worst,
			r.receipts, median(r.receiptTimes), r.deepIdle, r.lightIdle, r.deprioritized, r.doubled, r.failed)
	}
	return w.Flush()
}
