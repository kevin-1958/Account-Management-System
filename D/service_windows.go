//go:build windows

package main

import (
	"context"
	"errors"
	"fmt"
	"os/exec"
	"time"

	"golang.org/x/sys/windows/svc"
	"golang.org/x/sys/windows/svc/mgr"
)

const (
	serviceName        = "TanboAccountServer"
	serviceDisplayName = "团播账号管理系统"
	serviceDescription = "局域网团播账号管理系统 Web 服务；开机自动启动，供浏览器与安卓端访问。"
)

type serviceHandler struct {
	app *App
}

// Execute 实现 SCM 要求的服务生命周期回调。
func (h *serviceHandler) Execute(_ []string, r <-chan svc.ChangeRequest, changes chan<- svc.Status) (bool, uint32) {
	const accepted = svc.AcceptStop | svc.AcceptShutdown
	changes <- svc.Status{State: svc.StartPending}

	errCh := make(chan error, 1)
	go func() { errCh <- h.app.Serve() }()

	changes <- svc.Status{State: svc.Running, Accepts: accepted}
	for {
		select {
		case err := <-errCh:
			if err != nil {
				logf("服务内部错误：%v", err)
				changes <- svc.Status{State: svc.Stopped}
				return false, 1
			}
			changes <- svc.Status{State: svc.Stopped}
			return false, 0
		case c := <-r:
			switch c.Cmd {
			case svc.Interrogate:
				changes <- c.CurrentStatus
			case svc.Stop, svc.Shutdown:
				changes <- svc.Status{State: svc.StopPending}
				ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
				if err := h.app.Shutdown(ctx); err != nil {
					logf("停止 HTTP 服务时出错：%v", err)
				}
				cancel()
				changes <- svc.Status{State: svc.Stopped}
				return false, 0
			}
		}
	}
}

func isWindowsService() bool {
	ok, err := svc.IsWindowsService()
	return err == nil && ok
}

func runService(app *App) error {
	logf("以 Windows 服务方式启动：%s", serviceName)
	return svc.Run(serviceName, &serviceHandler{app: app})
}

func installService(exePath string) error {
	m, err := mgr.Connect()
	if err != nil {
		return fmt.Errorf("连接服务管理器失败（请右键以管理员身份运行）：%w", err)
	}
	defer m.Disconnect()

	if s, err := m.OpenService(serviceName); err == nil {
		// 已安装：顺便把启动类型修成自动，并尝试启动，便于“修复自启动”
		if err := s.UpdateConfig(mgr.Config{
			DisplayName: serviceDisplayName,
			Description: serviceDescription,
			StartType:   mgr.StartAutomatic,
			Dependencies: []string{"Tcpip"},
		}); err != nil {
			logf("更新服务配置失败：%v", err)
		}
		_ = exec.Command("sc.exe", "config", serviceName, "start=", "auto").Run()
		_ = exec.Command("sc.exe", "failure", serviceName, "reset=", "86400",
			"actions=", "restart/5000/restart/10000/restart/30000").Run()
		_ = s.Start()
		s.Close()
		return nil
	}
	s, err := m.CreateService(serviceName, exePath, mgr.Config{
		DisplayName: serviceDisplayName,
		Description: serviceDescription,
		StartType:   mgr.StartAutomatic,
		Dependencies: []string{"Tcpip"},
	})
	if err != nil {
		return fmt.Errorf("创建服务失败：%w", err)
	}
	defer s.Close()

	// 崩溃后自动重启（5s / 10s / 30s），每天重置计数。
	if out, err := exec.Command("sc.exe", "failure", serviceName, "reset=", "86400",
		"actions=", "restart/5000/restart/10000/restart/30000").CombinedOutput(); err != nil {
		logf("设置失败重启策略失败：%v %s", err, string(out))
	}
	// 自动启动（非延迟），开机即拉起；网络未就绪也不影响 0.0.0.0 监听。
	if out, err := exec.Command("sc.exe", "config", serviceName, "start=", "auto").CombinedOutput(); err != nil {
		logf("设置自动启动失败：%v %s", err, string(out))
	}
	if err := s.Start(); err != nil {
		return fmt.Errorf("服务已安装，但启动失败：%w", err)
	}
	return nil
}

func uninstallService() error {
	m, err := mgr.Connect()
	if err != nil {
		return fmt.Errorf("连接服务管理器失败（请右键以管理员身份运行）：%w", err)
	}
	defer m.Disconnect()

	s, err := m.OpenService(serviceName)
	if err != nil {
		return errors.New("服务未安装")
	}
	defer s.Close()

	st, err := s.Query()
	if err == nil && st.State != svc.Stopped {
		_, _ = s.Control(svc.Stop)
		for i := 0; i < 30; i++ {
			st, err = s.Query()
			if err != nil || st.State == svc.Stopped {
				break
			}
			time.Sleep(400 * time.Millisecond)
		}
	}
	if err := s.Delete(); err != nil {
		return fmt.Errorf("删除服务失败：%w", err)
	}
	return nil
}

func restartService() error {
	m, err := mgr.Connect()
	if err != nil {
		return fmt.Errorf("连接服务管理器失败（请右键以管理员身份运行）：%w", err)
	}
	defer m.Disconnect()
	s, err := m.OpenService(serviceName)
	if err != nil {
		return errors.New("服务未安装")
	}
	defer s.Close()

	_, _ = s.Control(svc.Stop)
	for i := 0; i < 30; i++ {
		st, err := s.Query()
		if err != nil || st.State == svc.Stopped {
			break
		}
		time.Sleep(300 * time.Millisecond)
	}
	return s.Start()
}
