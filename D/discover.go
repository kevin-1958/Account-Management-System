package main

import (
	"encoding/json"
	"net"
	"os"
	"strings"
	"time"
)

// startDiscovery 在 UDP 上监听局域网探测包，供安卓端自动发现服务器。
func startDiscovery(port, httpPort int, title string) {
	addr := &net.UDPAddr{IP: net.IPv4zero, Port: port}
	conn, err := net.ListenUDP("udp4", addr)
	if err != nil {
		logf("局域网发现功能不可用（UDP %d 绑定失败）：%v", port, err)
		return
	}
	logf("局域网发现已开启：UDP %d", port)
	go func() {
		defer conn.Close()
		buf := make([]byte, 2048)
		for {
			n, from, err := conn.ReadFromUDP(buf)
			if err != nil {
				if strings.Contains(err.Error(), "closed") {
					return
				}
				time.Sleep(200 * time.Millisecond)
				continue
			}
			msg := strings.TrimSpace(string(buf[:n]))
			if msg != "TANBO_DISCOVER_V1" && msg != "TANBO_DISCOVER" {
				continue
			}
			host, _ := os.Hostname()
			if host == "" {
				host = "服务器"
			}
			resp := map[string]any{
				"app":     appName,
				"name":    host,
				"title":   title,
				"ip":      localIPFor(from),
				"port":    httpPort,
				"version": appVersion,
			}
			b, err := json.Marshal(resp)
			if err != nil {
				continue
			}
			_, _ = conn.WriteToUDP(append(b, '\n'), from)
		}
	}()
}

// localIPFor 取到探测来源地址所用的本地网卡 IP，保证客户端拿到可直连的地址。
func localIPFor(from *net.UDPAddr) string {
	c, err := net.DialUDP("udp4", nil, from)
	if err != nil {
		return primaryLocalIP()
	}
	defer c.Close()
	if a, ok := c.LocalAddr().(*net.UDPAddr); ok && a.IP != nil && !a.IP.IsLoopback() {
		return a.IP.String()
	}
	return primaryLocalIP()
}

func primaryLocalIP() string {
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		return "127.0.0.1"
	}
	best := ""
	bestScore := -1
	for _, a := range addrs {
		ipnet, ok := a.(*net.IPNet)
		if !ok || ipnet.IP.IsLoopback() || ipnet.IP.To4() == nil {
			continue
		}
		ip := ipnet.IP
		score := 1
		if ip.IsLinkLocalUnicast() {
			score = 0
		} else if ip.IsPrivate() {
			score = 3
		}
		if score > bestScore {
			bestScore = score
			best = ip.String()
		}
	}
	if best != "" {
		return best
	}
	return "127.0.0.1"
}
