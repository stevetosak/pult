package main

import (
	"strings"
	"testing"
)

func TestSummarizeJoinsByIDAndTakesTheClockOffsetOut(t *testing.T) {
	sent := []sentRecord{
		{ID: "1", State: "swiped", Form: formData, SentAt: 1_000, OffsetMs: 500},
		{ID: "2", State: "swiped", Form: formData, SentAt: 10_000, OffsetMs: 500},
		{ID: "3", State: "swiped", Form: formData, SentAt: 20_000, OffsetMs: 500},
	}
	phone, err := decodeRecords[phoneRecord](strings.NewReader(`
{"event":"settings"}
{"event":"received","id":"1","receivedAt":2500,"processStart":2000,"priority":1,"originalPriority":1}
{"event":"handled","id":"1","shown":true,"shownAt":2600,"receipt":{"status":204,"tookMs":300}}
{"event":"received","id":"2","receivedAt":40500,"processStart":2000,"priority":2,"originalPriority":1}
{"event":"handled","id":"2","shown":false,"shownAt":null,"receipt":{"error":"timeout","tookMs":8000}}
{"event":"received","id":"2","receivedAt":50000,"processStart":2000,"priority":2,"originalPriority":1}
`))
	if err != nil {
		t.Fatal(err)
	}
	rows := summarize(sent, phone)
	if len(rows) != 1 {
		t.Fatalf("rows = %d, want 1", len(rows))
	}
	r := rows[0]
	if r.sent != 3 || r.received != 2 || r.shown != 1 || r.cold != 1 || r.doubled != 1 || r.deprioritized != 1 || r.receipts != 1 {
		t.Errorf("row = %+v", r)
	}
	if r.delays[0] != 1_100 || r.delays[1] != 30_000 {
		t.Errorf("delays = %v, want [1100 30000]", r.delays)
	}
}

func TestMedian(t *testing.T) {
	if got := median([]int64{9, 1, 5}); got != 5 {
		t.Errorf("odd: %d", got)
	}
	if got := median([]int64{9, 1, 5, 7}); got != 6 {
		t.Errorf("even: %d", got)
	}
}

func TestStartedByIsFalseForAnAppThatRanBeforeThePush(t *testing.T) {
	sent := sentRecord{SentAt: 20_000, OffsetMs: -800}
	open := phoneRecord{ProcessStart: 8_000, ReceivedAt: 19_700}
	closed := phoneRecord{ProcessStart: 19_500, ReceivedAt: 19_700}
	if open.startedBy(sent) || !closed.startedBy(sent) {
		t.Errorf("open = %v, closed = %v, want false and true", open.startedBy(sent), closed.startedBy(sent))
	}
}
