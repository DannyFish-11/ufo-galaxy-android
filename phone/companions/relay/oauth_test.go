package main

import (
	"net/http"
	"strings"
	"testing"
)

// OAuth paths go to a v3 phone with the browser's language; the redirect comes back to the browser.
func TestOAuthPathsAreForwardedToV3Phone(t *testing.T) {
	f := newFixture(t)
	f.pair(t)
	c := f.connectWith(t, subprotocol, subprotocolV2)
	done := make(chan struct{})
	go func() {
		defer close(done)
		in := readFrame(t, c)
		if in.Path != "/oauth/authorize" || in.Method != "POST" || in.Headers["accept-language"] != "zh-CN" || in.Headers["origin"] == "" {
			t.Errorf("unexpected request %+v", in)
		}
		sendFrame(t, c, frame{Type: "response", ID: in.ID, Status: 302, Headers: map[string]string{"location": "https://claude.ai/api/mcp/auth_callback?code=x"}})
	}()
	req, _ := http.NewRequest("POST", f.server.URL+"/oauth/authorize", strings.NewReader("action=allow&code=123456"))
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("Accept-Language", "zh-CN")
	req.Header.Set("Origin", f.server.URL)
	r, err := f.client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	<-done
	if r.StatusCode != 302 || r.Header.Get("Location") != "https://claude.ai/api/mcp/auth_callback?code=x" {
		t.Fatalf("redirect not passed through: %d %q", r.StatusCode, r.Header.Get("Location"))
	}
	if csp := r.Header.Get("Content-Security-Policy"); !strings.Contains(csp, "form-action 'self' https:") || !strings.Contains(csp, "style-src 'unsafe-inline'") || strings.Contains(csp, "script-src") {
		t.Fatalf("consent page policy %q", csp)
	}
}

// A v2 phone still serves MCP, never sees OAuth paths or the new header, and the browser gets a readable page.
func TestOAuthNeedsV3PhoneAndShowsPageWhenUnavailable(t *testing.T) {
	f := newFixture(t)
	f.pair(t)
	status, header, body := f.request(t, "GET", "/oauth/authorize?client_id=x", "", "", "")
	if status != 503 || !strings.HasPrefix(header.Get("Content-Type"), "text/html") || !strings.Contains(string(body), "Allow remote access") {
		t.Fatalf("offline consent page %d %s", status, body)
	}
	c := f.connectWith(t, subprotocolV2)
	status, _, body = f.request(t, "GET", "/oauth/authorize?client_id=x", "", "", "")
	if status != 503 || !strings.Contains(string(body), "Update Mika") {
		t.Fatalf("old phone consent page %d %s", status, body)
	}
	status, _, _ = f.request(t, "GET", "/.well-known/oauth-authorization-server", "", "", "")
	if status != 503 {
		t.Fatalf("metadata forwarded to v2 phone: %d", status)
	}
	done := make(chan struct{})
	go func() {
		defer close(done)
		in := readFrame(t, c)
		if _, ok := in.Headers["accept-language"]; ok {
			t.Error("v2 phone got accept-language")
		}
		sendFrame(t, c, frame{Type: "response", ID: in.ID, Status: 200, Headers: map[string]string{"content-type": "application/json"}, Body: []byte(`{}`)})
	}()
	req, _ := http.NewRequest("POST", f.server.URL+"/mcp", strings.NewReader(`{}`))
	req.Header.Set("Accept-Language", "en")
	r, err := f.client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	<-done
	if r.StatusCode != 200 {
		t.Fatalf("v2 mcp status %d", r.StatusCode)
	}
}
