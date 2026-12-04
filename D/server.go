package main

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"errors"
	"fmt"
	"math/big"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// Serve 启动 HTTP 服务并阻塞。
func (a *App) Serve() error {
	ports := []int{a.cfg.Port}
	if a.cfg.Port2 > 0 && a.cfg.Port2 != a.cfg.Port {
		ports = append(ports, a.cfg.Port2)
	}
	var ln net.Listener
	usedPort := 0
	var bindErrs []string
	for _, p := range ports {
		addr := fmt.Sprintf("%s:%d", a.cfg.Bind, p)
		l, err := net.Listen("tcp", addr)
		if err == nil {
			ln = l
			usedPort = p
			if p != a.cfg.Port {
				logf("主端口 %d 被占用，已自动改用备用端口 %d", a.cfg.Port, p)
			}
			break
		}
		bindErrs = append(bindErrs, fmt.Sprintf("%d(%v)", p, err))
	}
	if ln == nil {
		if alreadyRunning(a.cfg.Port) {
			return fmt.Errorf("端口 %d 已被本程序占用，可能已有一个实例正在运行", a.cfg.Port)
		}
		return fmt.Errorf("端口均监听失败（被占用或权限不足）：%s", strings.Join(bindErrs, "; "))
	}
	a.cfg.Port = usedPort
	addr := fmt.Sprintf("%s:%d", a.cfg.Bind, usedPort)
	startDiscovery(a.cfg.DiscoverPort, usedPort, a.cfg.Title)
	srv := &http.Server{
		Handler:           a.handler,
		ReadHeaderTimeout: 15 * time.Second,
		ReadTimeout:       60 * time.Second,
		WriteTimeout:      120 * time.Second,
		IdleTimeout:       120 * time.Second,
	}
	a.mu.Lock()
	a.srv = srv
	a.mu.Unlock()

	ip := primaryLocalIP()
	var err error
	if a.cfg.TLS {
		certFile, keyFile, cerr := a.ensureTLSCert()
		if cerr != nil {
			return fmt.Errorf("准备 HTTPS 证书失败：%w", cerr)
		}
		logf("HTTPS 服务已启动：监听 %s，本机访问 https://127.0.0.1:%d/ ，局域网访问 https://%s:%d/（证书：%s）",
			addr, a.cfg.Port, ip, a.cfg.Port, certFile)
		err = srv.ServeTLS(ln, certFile, keyFile)
	} else {
		logf("HTTP 服务已启动：监听 %s，本机访问 http://127.0.0.1:%d/ ，局域网访问 http://%s:%d/",
			addr, a.cfg.Port, ip, a.cfg.Port)
		err = srv.Serve(ln)
	}
	if errors.Is(err, http.ErrServerClosed) {
		return nil
	}
	return err
}

// Shutdown 优雅停止 HTTP 服务。
func (a *App) Shutdown(ctx context.Context) error {
	a.mu.Lock()
	srv := a.srv
	a.mu.Unlock()
	if srv == nil {
		return nil
	}
	return srv.Shutdown(ctx)
}

// ensureTLSCert 返回证书/私钥路径；未配置时自动生成自签名证书（data/tls）。
func (a *App) ensureTLSCert() (string, string, error) {
	certFile := a.cfg.TLSCert
	keyFile := a.cfg.TLSKey
	if certFile == "" || keyFile == "" {
		dir := filepath.Join(a.store.Dir(), "tls")
		certFile = filepath.Join(dir, "cert.pem")
		keyFile = filepath.Join(dir, "key.pem")
	}
	if fileExists(certFile) && fileExists(keyFile) {
		return certFile, keyFile, nil
	}
	if a.cfg.TLSCert != "" || a.cfg.TLSKey != "" {
		return "", "", errors.New("配置的证书或私钥不存在")
	}
	if err := os.MkdirAll(filepath.Dir(certFile), 0o700); err != nil {
		return "", "", err
	}
	priv, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		return "", "", err
	}
	serial, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 128))
	if err != nil {
		return "", "", err
	}
	host, _ := os.Hostname()
	ips := []net.IP{net.ParseIP("127.0.0.1"), net.ParseIP("::1")}
	if ip := net.ParseIP(primaryLocalIP()); ip != nil {
		ips = append(ips, ip)
	}
	tmpl := x509.Certificate{
		SerialNumber:          serial,
		Subject:               pkix.Name{CommonName: "TanboAccountServer", Organization: []string{"Tanbo"}},
		NotBefore:             time.Now().Add(-time.Hour),
		NotAfter:              time.Now().AddDate(10, 0, 0),
		KeyUsage:              x509.KeyUsageDigitalSignature | x509.KeyUsageKeyEncipherment,
		ExtKeyUsage:           []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		BasicConstraintsValid: true,
		DNSNames:              []string{"localhost", host},
		IPAddresses:           ips,
	}
	der, err := x509.CreateCertificate(rand.Reader, &tmpl, &tmpl, &priv.PublicKey, priv)
	if err != nil {
		return "", "", err
	}
	certOut, err := os.Create(certFile)
	if err != nil {
		return "", "", err
	}
	_ = pem.Encode(certOut, &pem.Block{Type: "CERTIFICATE", Bytes: der})
	_ = certOut.Close()
	keyOut, err := os.OpenFile(keyFile, os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0o600)
	if err != nil {
		return "", "", err
	}
	_ = pem.Encode(keyOut, &pem.Block{Type: "RSA PRIVATE KEY", Bytes: x509.MarshalPKCS1PrivateKey(priv)})
	_ = keyOut.Close()
	return certFile, keyFile, nil
}

func fileExists(p string) bool {
	st, err := os.Stat(p)
	return err == nil && !st.IsDir()
}