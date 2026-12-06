# 团播账号管理系统（Web + 安卓）

一套局域网使用的团播账号管理工具：**手机卡信息 + 抖音信息 + 团队/主持**统一管理，Windows 电脑跑服务，浏览器和安卓 App 共用同一套数据。

```
ZHGL/
├─ D/   Web 端：Go 服务 + 内嵌前端 + Windows 服务安装脚本（主程序）
└─ A/   安卓端：Java App，连接 D 的 HTTP 接口
```

![列表界面](D/docs/images/list.png)

## 快速开始

### 1. 部署 Web 服务（Windows）

**推荐：直接安装 MSI**

1. 双击根目录的 **`TanboAccountSetup.msi`**，按提示完成（UAC 选「是」）。
2. 安装程序会自动：装到 `C:\Program Files (x86)\TanboAccountServer`、注册 **开机自动启动** 的 Windows 服务、放行端口、创建开始菜单快捷方式。
3. 浏览器打开 `http://127.0.0.1:19180/` 或 `http://<服务器IP>:19180/`。
4. 登录 `admin / admin123`，立即到「设置 → 修改密码」。

> 之前装过旧版服务：先运行 `D\卸载服务.bat` 卸载旧服务，并备份 `D\data`（含 `db.key`），再安装 MSI 并按部署指南迁移数据。

完整步骤（第一步/第二步…）见 **[部署指南.md](部署指南.md)**。

端口：默认 `19180`，被占用时自动改用备用端口 `19181`；实际端口看 `data\logs\server-*.log`。

也可以不用 MSI：右键 `D\安装为服务.bat` → 以管理员身份运行。
固定 IP、MAC 绑定、备份等见 [D/docs/部署说明.md](D/docs/部署说明.md)。

### 2. 安装安卓 App

1. 把 `A\dist\TanboAccount-debug.apk` 传到手机安装（允许「安装未知来源应用」）。
2. 打开 App → 服务器地址点「扫描局域网」自动发现，或手填 `192.168.1.50:19180`。
3. 用同一套账号登录。

需要重新打包见 [A/README.md](A/README.md)。

## 文档索引

| 文档 | 内容 |
|---|---|
| [部署指南.md](部署指南.md) | **安装 MSI、迁移数据、开机自启、双端口、二维码、常见问题（推荐先看）** |
| [项目迁移与重构指南.md](项目迁移与重构指南.md) | **换电脑/重装/从源码重构：环境、构建、数据迁移、验收、排错（最完整）** |
| [D/README.md](D/README.md) | Web 端功能、目录、脚本、常见问题 |
| [D/docs/部署说明.md](D/docs/部署说明.md) | 服务安装、无窗口原理、开机自启、固定 IP/MAC、防火墙、备份、升级、排错 |
| [D/docs/使用说明.md](D/docs/使用说明.md) | 界面操作：筛选、排序、新增、交接、记录、导出、设置 |
| [D/docs/API.md](D/docs/API.md) | Web 与安卓共用的 HTTP 接口约定 |
| [A/README.md](A/README.md) | 安卓端构建、连接、页面说明 |
| [A/docs/设计说明.md](A/docs/设计说明.md) | 安卓端包结构、页面流、接口封装 |

## 技术栈

| 端 | 技术 | 说明 |
|---|---|---|
| Web 服务 | Go 1.22+（标准库 + `golang.org/x/sys`，已 vendor） | 单 exe，内嵌前端，无外部数据库；`data\db.json` 原子写入 + 每小时备份 |
| Web 前端 | 原生 HTML/CSS/JS | 无构建、无 CDN，浅色界面，适配手机浏览器 |
| Windows 部署 | Windows 服务（SCM） | 开机自动启动、崩溃重启、无控制台窗口 |
| 安卓端 | Java + AndroidX（minSdk 23 / targetSdk 34） | HttpURLConnection + org.json，UDP 广播自动发现服务器 |

## 两个端的对应关系

- 接口、字段、状态值完全一致，见 `D/docs/API.md`；
- 状态：`using` 正在使用、`new` 新号、`wait_reg` 待注册、`wait_real` 待实名、`wait_del` 待注销、`deleted` 已注销、`banned` 封号、`other` 其他；
- 列表排序由服务端统一计算（账号状态 → 未分团 → 团队 → 号卡实名人），两端显示一致；
- 团队、主持、账号状态的下拉选项都来自 `GET /api/meta`，新增后两端自动出现。

## 环境要求

- 服务器：Windows 10/11 64 位（安装服务需管理员权限）
- 重新编译 Web：Go 1.22+（本机 `C:\GoSDK\go`，`D\build.ps1` 会自动找）
- 重新编译安卓：JDK 17、Android SDK（platform 34 / build-tools 34.0.0）、Gradle 8.7，`A\local.properties` 指向 SDK
- 手机与服务器在同一局域网

## 数据与安全

- 所有数据在 `D\data\db.json`，自动保留 `db.json.bak` 与每小时快照；
- 密码 PBKDF2-HMAC-SHA256 加盐存储，登录令牌 HMAC 签名、默认 7 天有效；
- 仅限内网使用，不要把 19180 端口映射到公网；如需外网请加 HTTPS 反向代理；
- 首次部署务必修改默认密码，并为每位同事单独开账号。
