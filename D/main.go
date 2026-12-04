package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"time"
)

func main() {
	exePath, err := os.Executable()
	if err != nil {
		exePath = "TanboAccountServer.exe"
	}
	exeDir := filepath.Dir(exePath)
	_ = os.Chdir(exeDir) // 工作目录固定为 exe 所在目录，服务模式下同样生效

	install := flag.Bool("install", false, "安装为 Windows 服务（需管理员权限）")
	uninstall := flag.Bool("uninstall", false, "卸载 Windows 服务（需管理员权限）")
	restart := flag.Bool("restart", false, "重启 Windows 服务（需管理员权限）")
	port := flag.Int("port", 0, "临时覆盖监听端口")
	dataDir := flag.String("data", "", "临时覆盖数据目录")
	openUI := flag.Bool("open", false, "启动后在浏览器打开管理界面")
	showVer := flag.Bool("version", false, "显示版本号")
	seed := flag.Bool("seed-demo", false, "写入演示数据（仅用于试用体验）")
	tlsFlag := flag.Bool("tls", false, "启用 HTTPS（自签名证书）")
	noEncrypt := flag.Bool("no-encrypt", false, "关闭数据文件加密")
	flag.Parse()

	cfg := loadConfig(exeDir)
	if *port > 0 {
		cfg.Port = *port
	}
	if *dataDir != "" {
		cfg.DataDir = *dataDir
	}
	if *tlsFlag {
		cfg.TLS = true
	}
	if *noEncrypt {
		cfg.EncryptData = false
	}
	dataRoot := cfg.DataDir
	if !filepath.IsAbs(dataRoot) {
		dataRoot = filepath.Join(exeDir, dataRoot)
	}
	initLogging(filepath.Join(dataRoot, "logs"))

	if *showVer {
		fmt.Println("团播账号管理系统 服务端 v" + appVersion)
		return
	}

	if *install {
		if err := installService(exePath); err != nil {
			writeInstallLog("安装失败：" + err.Error())
			return
		}
		writeInstallLog("安装成功：服务名 " + serviceName + "，端口 " + strconv.Itoa(cfg.Port) + "，已设置为开机自动启动")
		return
	}
	if *uninstall {
		if err := uninstallService(); err != nil {
			writeInstallLog("卸载失败：" + err.Error())
			return
		}
		writeInstallLog("卸载成功：服务 " + serviceName + " 已删除")
		return
	}
	if *restart {
		if err := restartService(); err != nil {
			writeInstallLog("重启失败：" + err.Error())
			return
		}
		writeInstallLog("重启成功：服务 " + serviceName)
		return
	}

	if alreadyRunning(cfg.Port) {
		logf("端口 %d 上已有本程序实例在运行，本次启动跳过", cfg.Port)
		if *openUI {
			openBrowser(cfg.Port)
		}
		return
	}

	store, err := OpenStore(dataRoot, cfg.EncryptData)
	if err != nil {
		logf("数据初始化失败：%v", err)
		return
	}
	if *seed {
		if err := seedDemoData(store); err != nil {
			logf("演示数据写入跳过：%v", err)
		}
	}

	app := NewApp(cfg, store)
	// 启动时先扫一次：补齐历史注销账号的倒计时、处理关机期间到期的账号
	store.SweepDeregister()
	// 历史数据：号卡实名人去掉「名下」后缀（展示时统一带【名下】）
	if n := store.NormalizeOwnerNames(); n > 0 {
		logf("号卡实名人已规范化 %d 条（去掉名下后缀）", n)
	}
	if n := store.BackfillTeamLeaders(); n > 0 {
		logf("团队主持已补齐 %d 个", n)
	}
	if d, r := store.BackfillAccountRecords(); d > 0 || r > 0 {
		logf("历史记录补录：注销 %d 条 / 新增 %d 条", d, r)
	}
	go startDeregisterSweeper(store)

	if *openUI {
		go func() {
			time.Sleep(700 * time.Millisecond)
			openBrowser(cfg.Port)
		}()
	}

	if isWindowsService() {
		if err := runService(app); err != nil {
			logf("服务运行结束：%v", err)
		}
		return
	}

	logf("以控制台模式启动 v%s，数据目录 %s", appVersion, dataRoot)
	if err := app.Serve(); err != nil {
		logf("HTTP 服务退出：%v", err)
	}
}

// startDeregisterSweeper 每 30 秒检查一次注销倒计时，到期自动把状态改为待注册。
func startDeregisterSweeper(store *Store) {
	ticker := time.NewTicker(30 * time.Second)
	defer ticker.Stop()
	for range ticker.C {
		store.SweepDeregister()
	}
}

// alreadyRunning 判断端口上是否已经是本程序（避免重复启动导致端口冲突）。
func alreadyRunning(port int) bool {
	client := &http.Client{Timeout: 900 * time.Millisecond}
	resp, err := client.Get(fmt.Sprintf("http://127.0.0.1:%d/api/health", port))
	if err != nil {
		return false
	}
	defer resp.Body.Close()
	var body struct {
		Data struct {
			App string `json:"app"`
		} `json:"data"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&body); err != nil {
		return false
	}
	return body.Data.App == appName
}

func openBrowser(port int) {
	url := fmt.Sprintf("http://127.0.0.1:%d/", port)
	if err := exec.Command("rundll32", "url.dll,FileProtocolHandler", url).Start(); err != nil {
		logf("打开浏览器失败：%v", err)
	}
}
