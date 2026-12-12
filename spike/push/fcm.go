package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"strconv"
	"time"

	"golang.org/x/oauth2"
	"golang.org/x/oauth2/google"
)

const fcmScope = "https://www.googleapis.com/auth/firebase.messaging"

// The forms of a push that the spike compares.
const (
	formData         = "data"         // v1 data message: the app starts and shows it
	formNotification = "notification" // v1 notification message: Play services may show it
	formRemote       = "remote"       // android_v2 remote_notification, a preview
)

// push is one numbered message.
type push struct {
	ID      string
	Form    string
	Channel string
	// Exit asks the app to end its own process after it handled the push.
	Exit   bool
	TTL    time.Duration
	SentAt time.Time
}

// sender talks to FCM HTTP v1 as the service account that
// GOOGLE_APPLICATION_CREDENTIALS names.
type sender struct {
	client         *http.Client
	url            string
	installationID string
}

func newSender(ctx context.Context, installationID string) (*sender, error) {
	creds, err := google.FindDefaultCredentials(ctx, fcmScope)
	if err != nil {
		return nil, errors.New("no credentials: set GOOGLE_APPLICATION_CREDENTIALS to the service account's file")
	}
	if creds.ProjectID == "" {
		return nil, errors.New("the credentials name no project")
	}
	return &sender{
		client:         oauth2.NewClient(ctx, creds.TokenSource),
		url:            "https://fcm.googleapis.com/v1/projects/" + creds.ProjectID + "/messages:send",
		installationID: installationID,
	}, nil
}

// warmUp gets the access token, so the first push's delay does not hold the login.
func (s *sender) warmUp() error {
	transport, ok := s.client.Transport.(*oauth2.Transport)
	if !ok {
		return nil
	}
	_, err := transport.Source.Token()
	if err != nil {
		return errors.New("the login with the service account failed")
	}
	return nil
}

// send returns nil when FCM accepted the push.
func (s *sender) send(ctx context.Context, p push) error {
	body, err := json.Marshal(map[string]any{"message": s.message(p)})
	if err != nil {
		return err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, s.url, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	res, err := s.client.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if res.StatusCode == http.StatusOK {
		return nil
	}
	var fault struct {
		Error struct {
			Status  string `json:"status"`
			Message string `json:"message"`
		} `json:"error"`
	}
	_ = json.NewDecoder(res.Body).Decode(&fault)
	return fmt.Errorf("FCM: %d %s: %s", res.StatusCode, fault.Error.Status, fault.Error.Message)
}

func (s *sender) message(p push) map[string]any {
	data := map[string]string{
		"id":      p.ID,
		"sentAt":  strconv.FormatInt(p.SentAt.UnixMilli(), 10),
		"channel": p.Channel,
	}
	if p.Exit {
		data["exit"] = "1"
	}
	ttl := strconv.Itoa(int(p.TTL.Seconds())) + "s"
	m := map[string]any{"fid": s.installationID, "data": data}
	shown := map[string]any{
		"title":      "Push " + p.ID,
		"body":       "A test of the spike",
		"channel_id": p.Channel,
		"tag":        p.ID,
	}
	switch p.Form {
	case formNotification:
		m["notification"] = map[string]any{"title": shown["title"], "body": shown["body"]}
		m["android"] = map[string]any{
			"priority": "high", "ttl": ttl,
			"notification": map[string]any{"channel_id": p.Channel, "tag": p.ID},
		}
	case formRemote:
		m["android_v2"] = map[string]any{
			"ttl":                 ttl,
			"remote_notification": map[string]any{"mutable_content": false, "notification": shown},
		}
	default:
		m["android"] = map[string]any{"priority": "high", "ttl": ttl}
	}
	return m
}
