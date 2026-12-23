package main

import (
	"context"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestProxyAddsSecretAndCallerAndDropsSpoofedHeaders(t *testing.T) {
	var got http.Header
	var path string
	mika := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		got, path = r.Header.Clone(), r.URL.RequestURI()
		w.Header().Set("Location", "https://claude.ai/cb?code=1")
		w.WriteHeader(http.StatusFound)
	}))
	defer mika.Close()

	front := httptest.NewUnstartedServer(newProxy(strings.TrimPrefix(mika.URL, "http://"), strings.Repeat("s", 43)))
	front.Config.ConnContext = func(ctx context.Context, c net.Conn) context.Context {
		return context.WithValue(ctx, callerKey{}, "203.0.113.7")
	}
	front.Start()
	defer front.Close()

	req, _ := http.NewRequest("POST", front.URL+"/oauth/token?x=1", strings.NewReader("a=b"))
	req.Header.Set("X-Mika-Tailscale", "forged")
	req.Header.Set("X-Mika-Caller", "127.0.0.1")
	req.Header.Set("Authorization", "Bearer t")
	req.Header.Set("Accept-Language", "zh-CN")
	client := &http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	resp, err := client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	io.Copy(io.Discard, resp.Body)
	resp.Body.Close()

	if resp.StatusCode != http.StatusFound || resp.Header.Get("Location") != "https://claude.ai/cb?code=1" {
		t.Fatalf("response not passed through: %d %q", resp.StatusCode, resp.Header.Get("Location"))
	}
	if path != "/oauth/token?x=1" {
		t.Fatalf("path %q", path)
	}
	if v := got.Values("X-Mika-Tailscale"); len(v) != 1 || v[0] != strings.Repeat("s", 43) {
		t.Fatalf("secret %q", v)
	}
	if v := got.Values("X-Mika-Caller"); len(v) != 1 || v[0] != "203.0.113.7" {
		t.Fatalf("caller %q", v)
	}
	if got.Get("Authorization") != "Bearer t" || got.Get("Accept-Language") != "zh-CN" {
		t.Fatalf("headers not forwarded: %v", got)
	}
}

func TestProxyAnswers502WhenMikaIsDown(t *testing.T) {
	l, _ := net.Listen("tcp", "127.0.0.1:0")
	addr := l.Addr().String()
	l.Close()
	rec := httptest.NewRecorder()
	newProxy(addr, strings.Repeat("s", 43)).ServeHTTP(rec, httptest.NewRequest("GET", "/mcp", nil))
	if rec.Code != http.StatusBadGateway {
		t.Fatalf("status %d", rec.Code)
	}
}

func TestNetworkPutsAndroidDNSBeforeFallbacks(t *testing.T) {
	applyNetwork(network{Ifaces: []iface{{Name: "wlan0", Addrs: []string{"192.168.1.10/24", "bad"}}, {Name: "rmnet0"}},
		Default: "wlan0", DNS: []string{"192.168.1.1", "fe80::1%wlan0"}})
	ifs, _ := currentIfaces()
	if len(ifs) != 1 || ifs[0].Name != "wlan0" || len(ifs[0].AltAddrs) != 1 {
		t.Fatalf("ifaces %+v", ifs)
	}
	got := *dnsServers.Load()
	if got[0] != "192.168.1.1:53" || got[1] != "[fe80::1%wlan0]:53" || got[2] != fallbackDNS[0] {
		t.Fatalf("dns %v", got)
	}
}
