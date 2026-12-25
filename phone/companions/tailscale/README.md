# mika-tailscale

Gives Mika a public HTTPS address through the user's own Tailscale account, with no server of their own.
It embeds [tsnet](https://pkg.go.dev/tailscale.com/tsnet), joins the user's tailnet, listens with Tailscale
Funnel on `:443` and forwards every request unchanged to Mika's loopback-only endpoint. Mika authenticates
every request (access token or OAuth), exactly as for requests through the self-hosted gateway
(`companions/relay`).

The Android app builds it (`:app:tailscaleBinary`, needs Go) into `lib/arm64-v8a/libmikats.so` and runs it
as a child process while remote access via Tailscale is on.

The same program is also the phone's own way into the owner's private network, for reaching their computer
away from home (`crossdevice/PrivateNetwork.kt`). With `MIKA_TS_TARGET` set it publishes nothing: it signs in to
the owner's Headscale and opens a loopback port that leads to that one address. No Tailscale app, no VPN slot.

## Protocol with Mika

- Environment: `MIKA_TS_DIR` (node state), `MIKA_TS_UPSTREAM` (`127.0.0.1:port` of Mika's endpoint),
  `MIKA_TS_SECRET` (sent as `X-Mika-Tailscale` on every forwarded request), `MIKA_TS_HOSTNAME` (default `mika`).
  To reach the owner's computer instead: `MIKA_TS_TARGET` (`100.x.y.z:port`), `MIKA_TS_CONTROL` (Headscale's
  address) and, the first time, `TS_AUTHKEY`; `ready` then carries the loopback `host:port`.
- stdin, one JSON object per line: `{"net":{"ifaces":[{"name":"wlan0","addrs":["192.168.1.10/24"]}],"default":"wlan0","dns":["192.168.1.1"]}}`
  (the first line must carry the network), `{"logout":true}`. Closing stdin stops the process.
- stdout, one JSON object per line: `{"state":"login","url":…}`, `{"state":"funnel","url":…,"user":…}`,
  `{"state":"ready","url":"https://….ts.net","user":…}`, `{"state":"error","message":…}`, `{"state":"loggedOut"}`.
- Forwarded requests carry `X-Mika-Caller`: the real client address (for Funnel, the address on the internet).
  Callers' own `X-Mika-Tailscale*` / `X-Mika-Caller` headers are dropped.

## Development

```sh
go test ./...
GOOS=android GOARCH=arm64 CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o libmikats.so .
python3 notices.py libmikats.so   # after changing go.mod: regenerate the bundled license texts
```

The Android-specific parts (interfaces and DNS handed in by Mika, the certificate LocalAPI handler that
Tailscale leaves out of Android builds) follow the approach of [droidpod](https://github.com/HyunSeob/droidpod).
