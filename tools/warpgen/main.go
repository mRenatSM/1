package main

import (
	"bytes"
	"crypto/ecdh"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"strconv"
	"time"
)

func generate() error {
	key, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return err
	}
	body, err := json.Marshal(map[string]string{"key": base64.StdEncoding.EncodeToString(key.PublicKey().Bytes()), "install_id": "", "fcm_token": "", "serial_number": "", "locale": "en_US", "model": "AdaptiveDPI", "tos": time.Now().UTC().Format(time.RFC3339), "key_type": "curve25519", "tunnel_type": "wireguard"})
	if err != nil {
		return err
	}
	req, err := http.NewRequest("POST", "https://api.cloudflareclient.com/v0a5641/reg", bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("User-Agent", "AdaptiveDPI/0.6")
	client := &http.Client{Timeout: 20 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return fmt.Errorf("WARP API HTTP %d", resp.StatusCode)
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, 262145))
	if err != nil {
		return err
	}
	if len(data) > 262144 {
		return fmt.Errorf("response too large")
	}
	var result struct {
		Config struct {
			ClientID  string `json:"client_id"`
			Interface struct {
				Addresses struct {
					V4 string `json:"v4"`
					V6 string `json:"v6"`
				} `json:"addresses"`
			} `json:"interface"`
			Peers []struct {
				PublicKey string `json:"public_key"`
				Endpoint  struct {
					Host  string `json:"host"`
					V4    string `json:"v4"`
					Ports []int  `json:"ports"`
				} `json:"endpoint"`
			} `json:"peers"`
		} `json:"config"`
	}
	if err = json.Unmarshal(data, &result); err != nil {
		return err
	}
	c := result.Config
	if len(c.Peers) != 1 {
		return fmt.Errorf("missing peer")
	}
	p := c.Peers[0]
	pub, err := base64.StdEncoding.DecodeString(p.PublicKey)
	if err != nil || len(pub) != 32 {
		return fmt.Errorf("invalid peer key")
	}
	reserved, err := base64.StdEncoding.DecodeString(c.ClientID)
	if err != nil || len(reserved) != 3 {
		return fmt.Errorf("invalid client id")
	}
	if net.ParseIP(c.Interface.Addresses.V4).To4() == nil {
		return fmt.Errorf("invalid address")
	}
	endpoint := p.Endpoint.Host
	if endpoint == "" {
		port := 2408
		if len(p.Endpoint.Ports) > 0 {
			port = p.Endpoint.Ports[0]
		}
		endpoint = net.JoinHostPort(p.Endpoint.V4, strconv.Itoa(port))
	}
	if h, port, e := net.SplitHostPort(endpoint); e != nil || h == "" || port == "" {
		return fmt.Errorf("invalid endpoint")
	}
	addresses := []string{c.Interface.Addresses.V4 + "/32"}
	if ip := net.ParseIP(c.Interface.Addresses.V6); ip != nil && ip.To4() == nil {
		addresses = append(addresses, c.Interface.Addresses.V6+"/128")
	}
	return json.NewEncoder(os.Stdout).Encode(map[string]any{"protocol": "wireguard", "settings": map[string]any{"secretKey": base64.StdEncoding.EncodeToString(key.Bytes()), "address": addresses, "peers": []any{map[string]any{"publicKey": p.PublicKey, "endpoint": endpoint, "keepAlive": 25}}, "reserved": []int{int(reserved[0]), int(reserved[1]), int(reserved[2])}, "noKernelTun": true, "mtu": 1280}})
}
func main() {
	if err := generate(); err != nil {
		fmt.Fprintln(os.Stderr, "WARP registration failed:", err)
		os.Exit(1)
	}
}
