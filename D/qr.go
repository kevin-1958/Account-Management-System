package main

import (
	"net/http"
	"strconv"
	"strings"

	qrcode "github.com/skip2/go-qrcode"
)

// handleQR 生成二维码 PNG（公开接口，仅用于扫码打开网页/下载 App）。
func (a *App) handleQR(w http.ResponseWriter, r *http.Request) {
	text := strings.TrimSpace(r.URL.Query().Get("text"))
	if text == "" || len(text) > 512 {
		errResp(w, http.StatusBadRequest, 2002, "二维码内容不合法")
		return
	}
	png, err := qrcode.Encode(text, qrcode.Medium, 320)
	if err != nil {
		errResp(w, http.StatusInternalServerError, 9000, "二维码生成失败")
		return
	}
	h := w.Header()
	h.Set("Content-Type", "image/png")
	h.Set("Cache-Control", "public, max-age=3600")
	h.Set("Content-Length", strconv.Itoa(len(png)))
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(png)
}

// handleAndroidDownload 下发内嵌的安卓安装包。
func (a *App) handleAndroidDownload(w http.ResponseWriter, r *http.Request) {
	data, err := webFS.ReadFile("web/download/TanboAccount.apk")
	if err != nil {
		errResp(w, http.StatusNotFound, 2003, "安装包不存在")
		return
	}
	h := w.Header()
	h.Set("Content-Type", "application/vnd.android.package-archive")
	h.Set("Content-Disposition", `attachment; filename="TanboAccount.apk"`)
	h.Set("Content-Length", strconv.Itoa(len(data)))
	h.Set("Cache-Control", "no-cache")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(data)
}
