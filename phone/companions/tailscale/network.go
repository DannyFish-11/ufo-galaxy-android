package main

import (
	"context"
	"io"
	"log"
	"net"
	"net/http"
	"net/netip"
	"os"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"tailscale.com/ipn/localapi"
	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

// network is what Mika reads from Android's ConnectivityManager. Apps cannot enumerate interfaces
// themselves (netlink is denied on Android 11+) and there is no /etc/resolv.conf.
type network struct {
	Ifaces  []iface  `json:"ifaces"`
	Default string   `json:"default"`
	DNS     []string `json:"dns"`
}

type iface struct {
	Name  string   `json:"name"`
	Addrs []string `json:"addrs"` // CIDR, e.g. 192.168.1.10/24
}

var (
	netMu      sync.RWMutex
	netIfaces  []netmon.Interface
	dnsServers atomic.Pointer[[]string]
	dnsNext    atomic.Uint32
)

// fallbackDNS is used when Android reports no DNS server, or alongside it when one does not answer.
var fallbackDNS = []string{"223.5.5.5:53", "1.1.1.1:53", "8.8.8.8:53"}

func applyNetwork(n network) {
	var list []netmon.Interface
	for i, f := range n.Ifaces {
		var addrs []net.Addr
		for _, a := range f.Addrs {
			if p, err := netip.ParsePrefix(a); err == nil {
				addrs = append(addrs, &net.IPNet{IP: p.Addr().AsSlice(), Mask: net.CIDRMask(p.Bits(), p.Addr().BitLen())})
			}
		}
		if len(addrs) == 0 {
			continue
		}
		list = append(list, netmon.Interface{
			Interface: &net.Interface{Index: i + 1, MTU: 1500, Name: f.Name, Flags: net.FlagUp | net.FlagRunning | net.FlagMulticast},
			AltAddrs:  addrs,
		})
	}
	netMu.Lock()
	netIfaces = list
	netMu.Unlock()
	setDefaultRoute(n.Default)

	servers := make([]string, 0, len(n.DNS)+len(fallbackDNS))
	for _, d := range n.DNS {
		if a, err := netip.ParseAddr(d); err == nil {
			servers = append(servers, netip.AddrPortFrom(a, 53).String())
		}
	}
	servers = append(servers, fallbackDNS...)
	dnsServers.Store(&servers)
}

func currentIfaces() ([]netmon.Interface, error) {
	netMu.RLock()
	defer netMu.RUnlock()
	return netIfaces, nil
}

// dialDNS takes the next server in turn: Go's resolver retries a failed query, so a server that does
// not answer is followed by the next one.
func dialDNS(ctx context.Context, network, _ string) (net.Conn, error) {
	list := fallbackDNS
	if p := dnsServers.Load(); p != nil {
		list = *p
	}
	addr := list[int(dnsNext.Add(1)-1)%len(list)]
	d := net.Dialer{Timeout: 3 * time.Second}
	return d.DialContext(ctx, network, addr)
}

func setupPlatform() {
	net.DefaultResolver = &net.Resolver{PreferGo: true, Dial: dialDNS}
	netmon.RegisterInterfaceGetter(currentIfaces)
	if os.Getenv("SSL_CERT_DIR") == "" {
		os.Setenv("SSL_CERT_DIR", "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts")
	}
}

const rebindPath = "mika-rebind"

func init() {
	// After Android switches networks, re-read the interfaces and rebind the sockets now instead of
	// waiting for the next timeout.
	localapi.Register(rebindPath, func(h *localapi.Handler, w http.ResponseWriter, r *http.Request) {
		if !h.PermitWrite || r.Method != http.MethodPost {
			http.Error(w, "denied", http.StatusForbidden)
			return
		}
		lb := h.LocalBackend()
		if nm := lb.NetMon(); nm != nil {
			nm.InjectEvent()
		}
		if lb.MagicConn() != nil {
			if err := lb.DebugRebind(); err != nil {
				http.Error(w, err.Error(), http.StatusInternalServerError)
				return
			}
		}
	})
}

func rebind(srv *tsnet.Server) {
	lc, err := srv.LocalClient()
	if err != nil {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	req, _ := http.NewRequestWithContext(ctx, http.MethodPost, "http://local-tailscaled.sock/localapi/v0/"+rebindPath, nil)
	resp, err := lc.DoLocalRequest(req)
	if err != nil {
		log.Printf("rebind: %v", err)
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		b, _ := io.ReadAll(io.LimitReader(resp.Body, 256))
		log.Printf("rebind: %d %s", resp.StatusCode, strings.TrimSpace(string(b)))
	}
}
