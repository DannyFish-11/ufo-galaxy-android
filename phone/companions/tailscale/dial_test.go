package main

import (
	"bufio"
	"context"
	"encoding/json"
	"io"
	"net"
	"os"
	"testing"
)

func TestTheLoopbackPortLeadsToTheOneTargetAndKeepsTheLastBytes(t *testing.T) {
	computer, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer computer.Close()
	go func() {
		c, err := computer.Accept()
		if err != nil {
			return
		}
		said, _ := io.ReadAll(c) // ends when the phone's side has closed its direction
		_, _ = c.Write(append([]byte("heard "), said...))
		_ = c.Close()
	}()

	r, w, _ := os.Pipe()
	old := os.Stdout
	os.Stdout = w
	defer func() { os.Stdout = old }()
	asked := make(chan string, 1)
	go func() {
		_ = lead(context.Background(), func(ctx context.Context, network, addr string) (net.Conn, error) {
			asked <- addr
			return net.Dial(network, computer.Addr().String())
		}, "100.64.0.1:9000")
	}()
	line, _ := bufio.NewReader(r).ReadBytes('\n')
	var e event
	if err := json.Unmarshal(line, &e); err != nil || e.State != "ready" {
		t.Fatalf("event %q: %v", line, err)
	}
	c, err := net.Dial("tcp", e.URL)
	if err != nil {
		t.Fatal(err)
	}
	_, _ = c.Write([]byte("hello"))
	_ = c.(*net.TCPConn).CloseWrite()
	got, _ := io.ReadAll(c)
	if string(got) != "heard hello" || <-asked != "100.64.0.1:9000" {
		t.Fatalf("got %q", got)
	}
}
