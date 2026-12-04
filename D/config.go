package main

import (
	"encoding/json"
	"os"
	"path/filepath"
)

// Config 是随 exe 放在同目录的 config.json，首次运行自动生成。
type Config struct {
	Bind         string   `json:"bind"`         // 监听地址，0.0.0.0 = 允许局域网访问
	Port         int      `json:"port"`         // 主 HTTP 端口
	Port2        int      `json:"port2"`        // 备用 HTTP 端口（主端口被占用时使用）
	DiscoverPort int      `json:"discoverPort"` // UDP 局域网发现端口
	DataDir      string   `json:"dataDir"`      // 数据目录（相对 exe 目录）
	Title        string   `json:"title"`        // 站点标题
	SessionDays  int      `json:"sessionDays"`  // 登录有效期（天）
	AllowOrigins []string `json:"allowOrigins"` // 跨域白名单，* 表示全部
	PublicURL    string   `json:"publicUrl"`    // 可选：对外访问地址提示，如 http://192.168.1.50:19180
	EncryptData  bool     `json:"encryptData"`  // 数据文件加密（AES-256-GCM，密钥 data/db.key）
	TLS          bool     `json:"tls"`          // 是否启用 HTTPS
	TLSCert      string   `json:"tlsCert"`      // 证书路径（留空自动生成自签名）
	TLSKey       string   `json:"tlsKey"`       // 私钥路径
}

func defaultConfig() Config {
	return Config{
		Bind:         "0.0.0.0",
		Port:         19180,
		Port2:        19181,
		DiscoverPort: 48888,
		DataDir:      "data",
		Title:        "团播账号管理系统",
		SessionDays:  7,
		AllowOrigins: []string{},
		EncryptData:  true,
	}
}

func normalizeConfig(c *Config) {
	if c.Port <= 0 || c.Port > 65535 {
		c.Port = 19180
	}
	if c.Port2 <= 0 || c.Port2 > 65535 || c.Port2 == c.Port {
		if c.Port < 65535 {
			c.Port2 = c.Port + 1
		} else {
			c.Port2 = c.Port - 1
		}
	}
	if c.Bind == "" {
		c.Bind = "0.0.0.0"
	}
	if c.DataDir == "" {
		c.DataDir = "data"
	}
	if c.Title == "" {
		c.Title = "团播账号管理系统"
	}
	if c.SessionDays <= 0 {
		c.SessionDays = 7
	}
	if c.DiscoverPort <= 0 || c.DiscoverPort > 65535 {
		c.DiscoverPort = 48888
	}
	if len(c.AllowOrigins) == 0 {
		c.AllowOrigins = []string{"*"}
	}
}

func loadConfig(exeDir string) Config {
	cfg := defaultConfig()
	p := filepath.Join(exeDir, "config.json")
	if b, err := os.ReadFile(p); err == nil {
		_ = json.Unmarshal(b, &cfg)
	} else {
		b, _ := json.MarshalIndent(cfg, "", "  ")
		_ = os.WriteFile(p, b, 0o644)
	}
	normalizeConfig(&cfg)
	return cfg
}
