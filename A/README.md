# 团播账号管理 · 安卓客户端

基于 Java 的安卓客户端，与同项目的 Go 服务端（`..\D`）通过局域网 HTTP API 通信，接口约定见
`..\D\docs\API.md`。界面全中文、浅色主题，支持账号增删改查、账号详情弹窗、改状态、批量交接、
操作记录、账号记录（新增 / 注销记录，可导出 xlsx）、团队管理（含主持与改名）、局域网服务器扫描、
HTTPS 自签名证书信任。

- 应用名：团播账号管理
- 包名 / ApplicationId：`com.tanbo.account`
- 版本：1.0.0（versionCode 1）
- 调试 APK：`dist/TanboAccount-debug.apk`

---

## 一、开发环境要求

| 项目 | 版本 / 路径 |
|---|---|
| JDK | 17（`C:\AndroidDev\jdk17`） |
| Gradle | 8.7（`C:\AndroidDev\gradle-8.7`） |
| Android Gradle Plugin | 8.5.2（已缓存） |
| Android SDK | `C:\AndroidDev\sdk`（platform `android-34`、build-tools `34.0.0`、platform-tools） |
| compileSdk / targetSdk | 34 |
| minSdk | 23（Android 6.0） |

工程为纯 Java（无 Kotlin 插件）、Groovy DSL、单 module `app`。依赖只有 AndroidX：
`appcompat`、`recyclerview`、`material`、`swiperefreshlayout`；网络使用 `HttpURLConnection`，
JSON 使用系统自带 `org.json`，**没有** Retrofit / Gson / OkHttp。

## 二、如何构建

`org.gradle.java.home` 与 `local.properties` 已指向本机 JDK / SDK，直接执行即可：

```powershell
# 方式一：使用本机 Gradle 8.7（推荐，无需下载发行版）
$env:JAVA_HOME = 'C:\AndroidDev\jdk17'
C:\AndroidDev\gradle-8.7\bin\gradle.bat -p C:\path\to\ZHGL\A assembleDebug

# 方式二：使用工程内 wrapper（首次会自动下载 Gradle 8.7 发行版）
cd C:\path\to\ZHGL\A
.\gradlew.bat assembleDebug
```

产物位置：

```
app\build\outputs\apk\debug\app-debug.apk
dist\TanboAccount-debug.apk        # 已复制一份，便于分发
```

构建/校验记录（含 badging、SHA256、明文 HTTP 校验）见 `docs\构建验证.txt`。
工程内已生成 Gradle wrapper（`gradlew.bat` + `gradle\wrapper\`），指定版本 8.7；
本机没有 wrapper 发行版缓存时建议仍直接用上面的 `gradle.bat` 构建。

安装到手机（开启 USB 调试后）：

```powershell
C:\AndroidDev\sdk\platform-tools\adb.exe install -r dist\TanboAccount-debug.apk
```

## 三、如何连接服务器

1. 手机与运行 Go 服务端的电脑连接**同一个局域网 / Wi-Fi**（同一网段，不能是访客网络）。
2. 服务端默认监听 `0.0.0.0:19180`，启动后可用浏览器访问 `http://<电脑IP>:19180` 确认。
3. Windows 防火墙需放行：
   - TCP `19180`（HTTP API，入站）
   - UDP `48888`（局域网发现，入站）
   第一次运行服务端时若弹出防火墙提示，请勾选「专用网络」并允许。
4. 手机浏览器先访问 `http://<电脑IP>:19180/api/health`，能看到 JSON 说明网络通。

## 四、如何设置服务器地址

- **登录页**：
  - 点「扫描」→ 客户端向 `255.255.255.255:48888` 广播 `TANBO_DISCOVER_V1`，1.5 秒内收集回包，
    弹出「主机名（IP:端口）」列表，点选即可填入；
  - 或手动输入 `IP:端口`，例如 `192.168.1.50:19180`。
- 地址会自动规范化：没写 `http://` 自动补上；没写端口自动补 `19180`；末尾多余的 `/` 会去掉。
- 登录成功后地址、token、用户名保存在 SharedPreferences 中，下次打开自动登录。
- **修改地址**：主页面右上角菜单 →「服务器设置」→ 修改后「保存地址」。地址变更会清空登录态并
  回到登录页（因为 token 与新服务器无关）。

## 五、功能说明

| 页面 | 功能 |
|---|---|
| 登录页 | 服务器地址（扫描 / 手输）、用户名、密码、记住密码、登录 |
| 主页面 | 关键字搜索（卡号/号卡实名人/抖音名/UID/抖音号）、状态筛选、团队筛选、总数、下拉刷新、上拉分页、FAB 新增；长按列表进入多选，底部「已选 N 个 / 交接 / 取消」；点击账号弹出只读「账号详情」；菜单：账号交接、新增账号记录、操作记录、账号记录、团队管理、服务器设置、退出登录 |
| 账号详情弹窗 | 只读展示全部字段（卡号、号卡实名人【名下】、来源、位置、抖音实名（需更换实名时橙色标记）、抖音名、UID、抖音号、公会、账号状态（已注销显示剩余小时与「注销于 yyyy-MM-dd」）、所属团队、账号主持、备注、创建/更新时间）；底部「编辑账号 / 改状态 / 关闭」 |
| 改状态 | 列出 8 种状态。切到「新号 / 正在使用」时，除「新号 → 正在使用」直接保存外，先弹窗确认抖音名 / 抖音号 / UID（后两项必填），再 PUT 完整账号；其他状态直接 PUT |
| 账号编辑 | 新增 / 编辑；「卡信息」卡号、号卡实名人、来源、位置；「抖音信息」实名、抖音名、UID、抖音号、公会、状态、团队、主持、备注；保存 / 删除（编辑时）；同时承担「编辑账号记录」（标题显示「编辑新增记录 / 编辑注销记录」） |
| 账号交接 | 勾选账号（主页面已勾选的会带过来），目标团队可选「保持不变 / 未分团（收回）/ 已有团队 / 新建团队」，目标主持可填新主持或勾选「清空账号主持」，备注后提交 |
| 操作记录 | 两个 Tab：操作记录 / 新增账号记录；关键字搜索；分页 |
| 账号记录 | 两个 Tab：新增账号记录（/api/records/reg）/ 账号注销记录（/api/records/dereg）；分页加载；行显示日期、手机卡号、号卡实名人、抖音实名、账号状态；点击查看只读详情，可编辑 / 删除该条记录；顶部「导出」下载 xlsx 并用系统分享（FileProvider） |
| 团队管理 | 弹窗列出 `/api/teams/full`：「团队名 + 主持：xxx（未设置显示未设置）」；新建需填团队名 + 主持名；每行「修改」可改团队名与主持（PUT /api/teams/{旧名}，服务端同步账号的团队/主持后客户端刷新列表与 meta）；长按删除 |
| 服务器设置 | 服务器地址（保存 / 扫描 / 测试连接）、信任自签名证书（HTTPS）开关、账号信息、修改密码（8-64 位且含字母和数字）、关于（版本、API 地址）、退出登录 |

列表顺序**完全按服务端返回顺序**（`sort=default`：账号状态 → 未分团 → 团队 → 号卡实名人），
客户端不做任何重排。列表项次要信息行为「抖音实名 · UID · 抖音号」（空值显示 —），
抖音实名需更换时显示橙色「需换实名」小标签，已注销显示「注销于 yyyy-MM-dd」小字。

## 六、接口使用对照（与 API.md 一致）

| 功能 | 请求 |
|---|---|
| 登录 | `POST /api/auth/login`（body 含 `username` `password` `device=android`） |
| 退出 | `POST /api/auth/logout` |
| 当前用户 | `GET /api/auth/me` |
| 修改密码 | `POST /api/auth/password`（`oldPassword` / `newPassword`，返回 `{token, expireAt}`，客户端保存新 token 后无需重新登录） |
| 元数据 | `GET /api/meta`（teams / hosts / sources / statuses） |
| 账号列表 | `GET /api/accounts?keyword&status&team&sort=default&page&pageSize`（团队 `__none__` = 未分团） |
| 账号详情 | `GET /api/accounts/{id}` |
| 新增账号 | `POST /api/accounts` |
| 修改账号 | `PUT /api/accounts/{id}` |
| 删除账号 | `DELETE /api/accounts/{id}` |
| 批量删除 | `POST /api/accounts/batch-delete`（`ids`） |
| 账号交接 | `POST /api/handovers`（`ids` `toTeam` `toHost` `remark`） |
| 操作日志 | `GET /api/logs?type&keyword&page&pageSize` |
| 团队（名称） | `GET /api/teams`、`DELETE /api/teams/{name}` |
| 团队（含主持） | `GET /api/teams/full`、`POST /api/teams`（`name`+`leader`）、`PUT /api/teams/{旧名}` |
| 新增 / 注销账号记录 | `GET /api/records/{reg\|dereg}?keyword&page&pageSize` |
| 修改 / 删除记录 | `PUT /api/records/{kind}/{id}`、`DELETE /api/records/{kind}/{id}` |
| 记录导出 | `GET /api/export?type=register-records\|dereg-records&format=xlsx`（返回 xlsx 字节流） |
| 健康检查 | `GET /api/health`（设置页「测试连接」） |

所有请求都带 `Authorization: Bearer <token>`；HTTP 401 或业务码 `1004` 时统一走
`BaseActivity.handleAuthError()`：清空本地登录态并跳回登录页。

## 七、实现约定（自行决定的细节）

- **手机卡号必填**：新增 / 编辑账号时若卡号为空会提示 `请填写手机卡号`（其余字段允许为空串，
  与 API「其余字段均可传空串」一致）。编辑「账号记录」快照时放宽为「卡号 / 抖音名 / UID / 抖音号至少一项」。
- **分页大小**：账号列表 20 条/页，操作记录与账号记录列表 30 条/页；滚动到底部自动加载下一页。
- **账号详情弹窗**：完全只读，字段一次性从列表数据展示（不再额外请求 `GET /api/accounts/{id}`）；
  「已注销」的剩余小时取 `deregisterDeadline - 当前时间`（向上取整），注销日期由
  `deregisterDeadline - deregisterHours` 反推，均按设备本地时区显示。
- **改状态**：只改状态时也走 `PUT /api/accounts/{id}` 整体覆盖，因此请求体会回传
  `realNameNeedChange` 与 `deregisterHours`，避免「需更换实名」标记被清空或注销倒计时被重置为 168 小时。
- **团队管理**做成弹窗（菜单入口），不单独占一个页面；新建/修改/删除后自动刷新团队列表、筛选下拉与账号列表。
  账号编辑页与交接页的团队下拉仍使用 `GET /api/meta` 的团队名（不含主持）。
- **账号记录页**：编辑复用 `AccountEditActivity`，通过 `recordKind` / `recordId` / `account`(JSON) extra 区分，
  保存走 `PUT /api/records/{kind}/{id}`、删除走 `DELETE /api/records/{kind}/{id}`，不影响当前账号数据；
  导出写入 `cache/exports/`，经 `FileProvider`（authority `com.tanbo.account.fileprovider`）+
  `ACTION_SEND` 交给系统分享面板，因此设备需要装有能接收文件的 App（如微信 / QQ / 邮件）。
- **交接页**：若从主页面带入了已勾选的账号，则只显示这些账号（并默认勾选）；若直接打开菜单
  「账号交接」则加载前 500 个账号供勾选。
- **密码**：勾选「记住密码」时以明文存于应用私有 SharedPreferences，取消勾选即清除。
  修改密码按服务端规则校验「8-64 位且同时包含字母和数字」，成功后保存服务端下发的新 token，无需重新登录。
- **HTTP / HTTPS**：`AndroidManifest.xml` 中 `android:usesCleartextTraffic="true"`，默认面向局域网明文 HTTP。
  自建 HTTPS 服务若使用自签名 / 私有 CA 证书，可在「服务器设置」打开「信任自签名证书（HTTPS）」；
  该开关只在 baseUrl 为 `https://` 且开关开启时生效（信任全部证书 + 跳过主机名校验），
  属于有中间人风险的调试选项，公共网络请勿开启。
- **状态颜色**：完全使用服务端 `/api/meta` 返回的 `statuses[].color`，非法颜色回退为 `#94A3B8`；
  「需更换实名」标签固定用橙色（`@color/warning`）。

## 八、常见问题

**1. 扫描不到服务器？**
- 确认手机与电脑在同一网段（电脑 `ipconfig` 与手机 Wi-Fi 的 IP 前三段相同）；
- 确认服务端已启动并监听 `0.0.0.0:19180`；
- Windows 防火墙放行 UDP 48888（发现）与 TCP 19180（API）；
- 部分路由器/企业 Wi-Fi 禁止广播（AP 隔离），此时扫描不可用，请手动输入 `IP:端口`。

**2. 提示「连接服务器超时 / 网络请求失败」？**
- 先用手机浏览器访问 `http://<电脑IP>:19180/api/health`；
- 检查电脑 IP 是否变化（DHCP 重新分配），必要时在路由器里给电脑绑定静态 IP；
- 服务器地址不要写成 `localhost` / `127.0.0.1`（那指向手机自己）。

**3. 登录提示「登录已过期，请重新登录」？**
token 失效或服务端重启导致会话失效，重新登录即可；若反复出现，检查手机与服务端的系统时间。

**4. 构建报错找不到 SDK / JDK？**
检查 `local.properties` 的 `sdk.dir` 与 `gradle.properties` 的 `org.gradle.java.home`
是否分别是本机 SDK、JDK 17 路径。

**5. 中文乱码？**
所有源码与资源文件均为 UTF-8；`gradle.properties` 已加 `-Dfile.encoding=UTF-8`。若在旧终端
查看构建日志乱码，执行 `[Console]::OutputEncoding = [Text.Encoding]::UTF8` 即可。

**6. 没有可用的模拟器？**
本机未创建 AVD，因此使用 `aapt2 dump badging` / `apkanalyzer` 校验 APK 元信息（包名、
launchable-activity、权限、版本）替代真机验证。真机安装命令见第二节。

## 九、目录结构

```
A\
├─ build.gradle              # 根构建脚本（声明 AGP 版本）
├─ settings.gradle           # 仓库与 module 配置
├─ gradle.properties         # JDK 路径、AndroidX 开关、UTF-8
├─ local.properties          # 本机 SDK 路径
├─ gradlew.bat / gradle\     # Gradle wrapper
├─ dist\TanboAccount-debug.apk
├─ docs\设计说明.md
├─ docs\构建验证.txt
└─ app\
   ├─ build.gradle
   └─ src\main\
      ├─ AndroidManifest.xml          # 注册 Activity + FileProvider
      ├─ java\com\tanbo\account\
      │  ├─ data\Session.java
      │  ├─ model\  Account / AcctRecord / Team / LogEntry / Meta / StatusDef / User / LoginResult / Page
      │  ├─ net\    ApiClient / ApiException / DiscoveryClient
      │  ├─ ui\     BaseActivity / Login / Main / AccountDetailDialog / AccountEdit / Handover / Logs / Records / Settings
      │  ├─ ui\adapter\ AccountAdapter / AccountPickAdapter / LogAdapter / RecordAdapter / TeamAdapter
      │  └─ util\   Async / ColorUtil / UiUtil
      └─ res\  layout / values / drawable / menu / xml(file_paths)
```
