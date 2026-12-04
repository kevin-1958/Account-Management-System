package main

import (
	"bytes"
	"embed"
	"mime"
	"net/http"
	"path"
	"path/filepath"
	"strings"
	"time"
)

//go:embed web
var webFS embed.FS

// serveWeb 提供内嵌的前端静态文件；非静态路径回退到 index.html。
func serveWeb(w http.ResponseWriter, r *http.Request, title string) {
	clean := path.Clean("/" + r.URL.Path)
	p := strings.TrimPrefix(clean, "/")
	if p == "" || p == "." {
		p = "index.html"
	}
	if strings.Contains(p, "..") {
		errResp(w, http.StatusBadRequest, 2002, "非法路径")
		return
	}
	data, err := webFS.ReadFile("web/" + p)
	if err != nil {
		if strings.Contains(filepath.Base(p), ".") {
			errResp(w, http.StatusNotFound, 2003, "文件不存在")
			return
		}
		// 前端使用 hash 路由，未知路径直接回首页。
		idx, _ := webFS.ReadFile("web/index.html")
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-cache")
		_, _ = w.Write(idx)
		return
	}
	ext := strings.ToLower(filepath.Ext(p))
	ctype := mime.TypeByExtension(ext)
	if ext == ".js" {
		ctype = "text/javascript; charset=utf-8"
	} else if ext == ".css" {
		ctype = "text/css; charset=utf-8"
	} else if ctype == "" {
		ctype = "application/octet-stream"
	}
	// 前端资源随 exe 一起更新：一律 no-cache，让浏览器每次回源校验，
	// 避免升级后仍用旧的 app.css / app.js（曾出现按钮样式不生效的问题）。
	w.Header().Set("Cache-Control", "no-cache, must-revalidate")
	w.Header().Set("Content-Type", ctype)
	http.ServeContent(w, r, p, time.Time{}, bytes.NewReader(data))
}
