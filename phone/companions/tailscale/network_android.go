//go:build android

package main

import (
	"log"
	"net/http"
	"strings"

	"errors"
	"maps"
	"tailscale.com/ipn/localapi"
	"tailscale.com/net/netmon"
	"tailscale.com/tsweb"
)

func setDefaultRoute(name string) {
	if name != "" {
		netmon.UpdateLastKnownDefaultRouteInterface(name)
	}
}

func init() {
	// Tailscale leaves the certificate LocalAPI handler out of Android builds (its Android app gets
	// certificates another way). Funnel needs it for the node's Let's Encrypt certificate.
	localapi.Register("cert/", func(h *localapi.Handler, w http.ResponseWriter, r *http.Request) {
		if !h.PermitWrite && !h.PermitCert {
			http.Error(w, "cert access denied", http.StatusForbidden)
			return
		}
		domain, ok := strings.CutPrefix(r.URL.Path, "/localapi/v0/cert/")
		if !ok || domain == "" {
			http.Error(w, "invalid cert domain", http.StatusBadRequest)
			return
		}
		pair, err := h.LocalBackend().GetCertPEMWithValidity(r.Context(), domain, 0)
		if err != nil {
			log.Printf("cert %s: %v", domain, err)
			if hs, ok := errors.AsType[tsweb.HTTPStatuser](err); ok {
				resp := hs.HTTPStatus()
				maps.Copy(w.Header(), resp.Header)
				http.Error(w, resp.Msg, resp.Code)
				return
			}
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		w.Header().Set("Content-Type", "text/plain")
		switch r.URL.Query().Get("type") {
		case "key":
			w.Write(pair.KeyPEM)
		case "pair":
			w.Write(pair.KeyPEM)
			w.Write(pair.CertPEM)
		default:
			w.Write(pair.CertPEM)
		}
	})
}
