package main

import (
	"context"
	"io"
	"log"
	"net"
	"time"
)

type dialer func(ctx context.Context, network, addr string) (net.Conn, error)

// lead opens a loopback port and carries every connection to target through the private network.
// Only that one address can be reached: another app on the phone that finds the port gets no further than the
// owner's computer, which asks for the device token. It returns when the port breaks.
func lead(ctx context.Context, dial dialer, target string) error {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return err
	}
	defer ln.Close()
	emit(event{State: "ready", URL: ln.Addr().String()})
	for {
		c, err := ln.Accept()
		if err != nil {
			return err
		}
		go carry(ctx, c, dial, target)
	}
}

func carry(ctx context.Context, local net.Conn, dial dialer, target string) {
	defer local.Close()
	c, stop := context.WithTimeout(ctx, 15*time.Second)
	remote, err := dial(c, "tcp", target)
	stop()
	if err != nil {
		log.Printf("dial %s: %v", target, err)
		return
	}
	defer remote.Close()
	done := make(chan struct{})
	go func() { pour(remote, local); close(done) }()
	pour(local, remote)
	<-done
}

// pour copies one direction and then closes only that direction, so the last bytes of the other one still arrive.
func pour(dst, src net.Conn) {
	_, _ = io.Copy(dst, src)
	if half, ok := dst.(interface{ CloseWrite() error }); ok {
		_ = half.CloseWrite()
	} else {
		_ = dst.Close()
	}
}
