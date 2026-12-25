// Command mika-tailscale gives Mika a public HTTPS address through the user's own Tailscale account
// (tsnet + Funnel) and forwards every request to Mika's loopback-only endpoint. Mika ships it as
// lib/arm64-v8a/libmikats.so and runs it as a child process while "remote access via Tailscale" is on.
//
// Mika → this process: environment variables MIKA_TS_DIR (node state), MIKA_TS_UPSTREAM (host:port of
// Mika's loopback endpoint), MIKA_TS_SECRET (proves to Mika that a request came through here),
// MIKA_TS_HOSTNAME; then JSON lines on stdin ({"net":…} for the current network, {"logout":true}).
// Closing stdin stops the process, so it never outlives Mika.
//
// With MIKA_TS_TARGET (host:port in the private network) it works the other way round, for cross-device:
// no Funnel, just a loopback port that leads to that one address (see dial.go). MIKA_TS_CONTROL is then
// Tailscale's own server, where the owner signs in, or the owner's Headscale with TS_AUTHKEY, the one-time key
// the computer hands out at pairing.
// This process → Mika: one JSON event per line on stdout ({"state":"login","url":…} and so on).
//
// No authentication happens here: Mika checks every request (access token or OAuth), the same as
// requests through the self-hosted gateway.
package main

import (
	"bufio"
	"context"
	"crypto/tls"
	"encoding/json"
	"log"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	"tailscale.com/client/local"
	"tailscale.com/ipn"
	"tailscale.com/tsnet"
)

// event is one line Mika reads on stdout.
type event struct {
	State   string `json:"state"`             // login, funnel, ready, error, loggedOut
	URL     string `json:"url,omitempty"`     // login: where to sign in; funnel: where to enable Funnel; ready: public base, or the loopback host:port
	User    string `json:"user,omitempty"`    // the Tailscale account, once signed in
	Message string `json:"message,omitempty"` // error
}

var outMu sync.Mutex

func emit(e event) {
	b, _ := json.Marshal(e)
	outMu.Lock()
	defer outMu.Unlock()
	os.Stdout.Write(append(b, '\n'))
}

// command is one line Mika writes on stdin.
type command struct {
	Net    *network `json:"net,omitempty"`
	Logout bool     `json:"logout,omitempty"`
}

func main() {
	log.SetOutput(os.Stderr)
	dir, upstream, secret := os.Getenv("MIKA_TS_DIR"), os.Getenv("MIKA_TS_UPSTREAM"), os.Getenv("MIKA_TS_SECRET")
	target, control := os.Getenv("MIKA_TS_TARGET"), os.Getenv("MIKA_TS_CONTROL")
	if dir == "" || target == "" && (upstream == "" || len(secret) < 32) {
		log.Fatal("MIKA_TS_DIR, and MIKA_TS_UPSTREAM with MIKA_TS_SECRET or MIKA_TS_TARGET, are required")
	}
	if target != "" {
		if control == "" {
			log.Fatal("MIKA_TS_CONTROL is required") // or tsnet would quietly sign in to Tailscale's own servers
		}
		os.Setenv("TS_NO_LOGS_NO_SUPPORT", "true") // tsnet uploads its logs to tailscale.com by default
	}
	hostname := os.Getenv("MIKA_TS_HOSTNAME")
	if hostname == "" {
		hostname = "mika"
	}
	setupPlatform()

	in := bufio.NewScanner(os.Stdin)
	in.Buffer(make([]byte, 64<<10), 64<<10)
	// The first line carries the network, which has to be known before the node starts.
	if in.Scan() {
		var c command
		if json.Unmarshal(in.Bytes(), &c) == nil && c.Net != nil {
			applyNetwork(*c.Net)
		}
	}

	// A key left out (TS_AUTHKEY) means: the identity kept in dir, or sign in.
	srv := &tsnet.Server{Hostname: hostname, Dir: dir, ControlURL: control, UserLogf: log.Printf, Logf: func(string, ...any) {}}
	defer srv.Close()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	logout := make(chan struct{})
	go func() {
		for in.Scan() {
			var c command
			if json.Unmarshal(in.Bytes(), &c) != nil {
				continue
			}
			if c.Net != nil {
				applyNetwork(*c.Net)
				go rebind(srv)
			}
			if c.Logout {
				close(logout)
				return
			}
		}
		os.Exit(0) // Mika went away
	}()

	if err := srv.Start(); err != nil {
		emit(event{State: "error", Message: err.Error()})
		os.Exit(1)
	}
	lc, err := srv.LocalClient()
	if err != nil {
		emit(event{State: "error", Message: err.Error()})
		os.Exit(1)
	}
	go func() {
		<-logout
		c, stop := context.WithTimeout(context.Background(), 15*time.Second)
		defer stop()
		if err := lc.Logout(c); err != nil {
			log.Printf("logout: %v", err)
		}
		emit(event{State: "loggedOut"})
		os.Exit(0)
	}()
	go watchLogin(ctx, lc, target != "")

	st, err := srv.Up(ctx)
	if err != nil {
		emit(event{State: "error", Message: err.Error()})
		os.Exit(1)
	}
	if target != "" {
		err := lead(ctx, srv.Dial, target)
		emit(event{State: "error", Message: err.Error()})
		os.Exit(1)
	}
	user := ""
	if u, ok := st.User[st.Self.UserID]; ok {
		user = u.LoginName
	}
	domain := strings.TrimSuffix(st.Self.DNSName, ".")
	base := "https://" + domain

	ln := listenFunnel(ctx, srv, lc, user)
	// The first certificate takes Let's Encrypt half a minute; get it before saying "ready" so the first
	// request from an AI does not time out.
	for {
		c, stop := context.WithTimeout(ctx, 2*time.Minute)
		_, _, err := lc.CertPair(c, domain)
		stop()
		if err == nil {
			break
		}
		emit(event{State: "error", Message: "certificate: " + err.Error()})
		time.Sleep(15 * time.Second)
	}
	emit(event{State: "ready", URL: base, User: user})

	hs := &http.Server{
		Handler:           logRequests(newProxy(upstream, secret)),
		ReadHeaderTimeout: 30 * time.Second,
		ConnContext:       withCaller,
	}
	err = hs.Serve(ln)
	emit(event{State: "error", Message: err.Error()})
	os.Exit(1)
}

// watchLogin reports the sign-in link whenever the node needs one. A node that leads to the owner's computer
// ends when its sign-in runs out: Mika starts it anew, and it asks to sign in then.
func watchLogin(ctx context.Context, lc *local.Client, leads bool) {
	w, err := lc.WatchIPNBus(ctx, ipn.NotifyInitialState)
	if err != nil {
		log.Printf("watch: %v", err)
		return
	}
	defer w.Close()
	in := false
	for {
		n, err := w.Next()
		if err != nil {
			return
		}
		if n.State != nil && *n.State == ipn.Running {
			in = true
		} else if n.State != nil && *n.State == ipn.NeedsLogin && in && leads {
			emit(event{State: "error", Message: "this phone has to sign in again"})
			os.Exit(1)
		}
		if n.BrowseToURL != nil && *n.BrowseToURL != "" {
			emit(event{State: "login", URL: *n.BrowseToURL})
		}
	}
}

// listenFunnel waits until the tailnet allows Funnel for this node. Until then it reports the page
// where the user turns it on with one click (HTTPS certificates and the Funnel policy together).
func listenFunnel(ctx context.Context, srv *tsnet.Server, lc *local.Client, user string) net.Listener {
	last := ""
	for {
		ln, err := srv.ListenFunnel("tcp", ":443")
		if err == nil {
			return ln
		}
		url := ""
		c, stop := context.WithTimeout(ctx, 20*time.Second)
		if resp, qerr := lc.QueryFeature(c, "funnel"); qerr == nil && resp != nil {
			url = resp.URL
		}
		stop()
		if key := err.Error() + url; key != last {
			last = key
			log.Printf("funnel: %v", err)
			emit(event{State: "funnel", URL: url, User: user})
		}
		time.Sleep(5 * time.Second)
	}
}

type callerKey struct{}

// withCaller remembers who is really calling: for Funnel connections that is the client on the
// internet, not the Funnel relay the TCP connection comes from.
func withCaller(ctx context.Context, c net.Conn) context.Context {
	if tc, ok := c.(*tls.Conn); ok {
		c = tc.NetConn()
	}
	if fc, ok := c.(*ipn.FunnelConn); ok {
		return context.WithValue(ctx, callerKey{}, fc.Src.Addr().String())
	}
	if host, _, err := net.SplitHostPort(c.RemoteAddr().String()); err == nil {
		return context.WithValue(ctx, callerKey{}, host)
	}
	return ctx
}

func caller(r *http.Request) string {
	if s, ok := r.Context().Value(callerKey{}).(string); ok {
		return s
	}
	return ""
}
