package main

import (
	"fmt"
	"os"
	"path/filepath"
	"sync"
	"time"
)

var (
	logMu   sync.Mutex
	logDirP string
	logDay  string
	logFile *os.File
)

// initLogging 初始化按天滚动的日志文件；控制台模式同时输出到标准输出。
func initLogging(dir string) {
	logDirP = dir
	_ = os.MkdirAll(dir, 0o755)
	logMu.Lock()
	defer logMu.Unlock()
	rotateLocked()
}

func rotateLocked() {
	day := time.Now().Format("20060102")
	if day == logDay && logFile != nil {
		return
	}
	if logFile != nil {
		_ = logFile.Close()
	}
	p := filepath.Join(logDirP, "server-"+day+".log")
	f, err := os.OpenFile(p, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o644)
	if err != nil {
		logFile = nil
		return
	}
	logFile = f
	logDay = day
	pruneLogFiles(30)
}

func pruneLogFiles(keepDays int) {
	entries, err := os.ReadDir(logDirP)
	if err != nil {
		return
	}
	cutoff := time.Now().AddDate(0, 0, -keepDays)
	for _, e := range entries {
		if e.IsDir() {
			continue
		}
		info, err := e.Info()
		if err != nil || info.ModTime().After(cutoff) {
			continue
		}
		_ = os.Remove(filepath.Join(logDirP, e.Name()))
	}
}

func logf(format string, args ...any) {
	msg := fmt.Sprintf(format, args...)
	line := time.Now().Format("2006-01-02 15:04:05.000") + " " + msg
	logMu.Lock()
	rotateLocked()
	if logFile != nil {
		_, _ = logFile.WriteString(line + "\n")
	}
	logMu.Unlock()
	// GUI 子系统构建下 stdout 无效，忽略错误即可。
	_, _ = fmt.Fprintln(os.Stdout, line)
}

// writeInstallLog 记录安装/卸载结果，供脚本读取展示（GUI 程序没有控制台）。
// 采用追加写入，保留最近若干次操作，便于事后排查。
func writeInstallLog(text string) {
	logf("INSTALL: %s", text)
	p := filepath.Join(logDirP, "install.log")
	f, err := os.OpenFile(p, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
	if err != nil {
		return
	}
	defer f.Close()
	_, _ = f.WriteString(time.Now().Format("2006-01-02 15:04:05") + " " + text + "\n")
}
