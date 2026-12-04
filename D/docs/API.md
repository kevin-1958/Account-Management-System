# 团播账号管理系统 · HTTP API 约定 v1

Web 端与安卓端共用同一套接口。服务默认监听 `0.0.0.0:19180`。

- Base URL：`http://<服务器局域网IP>:19180`
- 请求 / 响应均为 UTF-8 JSON（导出接口除外）。
- 鉴权：登录后拿到 `token`，之后每个请求带 `Authorization: Bearer <token>`（不再使用 Cookie）。修改密码会让旧 token 立即失效，需重新登录。新密码需 8-64 位且同时包含字母和数字。
- 统一响应包：`{"code":0,"msg":"ok","data":...}`；业务错误 `code != 0`，HTTP 状态码 4xx/5xx。

## 1. 鉴权

### POST /api/auth/login
```json
{"username":"admin","password":"admin123","device":"android|web"}
```
```json
{"code":0,"msg":"ok","data":{
  "token":"eyJ...",
  "expireAt":"2025-01-01T00:00:00Z",
  "user":{"id":"u1","username":"admin","name":"管理员","role":"admin"}
}}
```
错误：`code=1001` 用户名或密码错误，`code=1002` 账号已停用，`code=1003` 尝试次数过多（HTTP 429）。

### POST /api/auth/logout
无请求体。返回 `data:null`。

### GET /api/auth/me
```json
{"code":0,"data":{"user":{"id":"u1","username":"admin","name":"管理员","role":"admin"}}}
```

### POST /api/auth/password
```json
{"oldPassword":"admin123","newPassword":"abc12345"}
```
`newPassword` 长度 6–64。返回 `data:null`。

## 2. 元数据

### GET /api/meta
```json
{"code":0,"data":{
  "title":"团播账号管理系统",
  "version":"1.0.0",
  "teams":["一组","二组"],
  "hosts":["小张"],
  "sources":["营业厅","代办","自购"],
  "statuses":[
    {"key":"using","label":"正在使用","color":"#22c55e"},
    {"key":"new","label":"新号","color":"#3b82f6"},
    {"key":"wait_reg","label":"待注册","color":"#94a3b8"},
    {"key":"wait_real","label":"待实名","color":"#14b8a6"},
    {"key":"wait_del","label":"待注销","color":"#f59e0b"},
    {"key":"deleted","label":"已注销","color":"#64748b"},
    {"key":"banned","label":"封号","color":"#ef4444"},
    {"key":"other","label":"其他","color":"#a78bfa"}
  ]
}}
```
`hosts` 为现有账号中「账号主持」的去重列表（可为空数组）。

## 3. 账号

账号对象（`Account`）：
```json
{
  "id":"A00001",
  "cardNo":"13900000001",       // 手机卡号
  "ownerName":"张三",            // 号卡实名人（纯姓名，不带【名下】）
  "source":"营业厅",             // 来源
  "location":"A区-1号手机",      // 位置
  "realName":"张三",             // 抖音实名
  "realNameNeedChange":false,   // true=需更换实名（前端在实名下方显示小字标记）
  "douyinName":"团播-小张",      // 抖音名
  "uid":"123456789",            // UID
  "douyinId":"tb_xiaozhang",    // 抖音号
  "guild":"星火公会",            // 公会
  "status":"using",             // 账号状态 key
  "team":"一组",                 // 所属团队（空串 = 未分团）
  "host":"小张",                 // 账号主持
  "remark":"备用",
  "deregisterHours":168,        // 注销倒计时小时数（仅已注销有效，默认 168）
  "deregisterDeadline":"2025-01-08T10:00:00+08:00", // 倒计时到期时间，空表示无倒计时
  "createdAt":"2025-01-01T10:00:00+08:00",
  "updatedAt":"2025-01-01T10:00:00+08:00",
  "createdBy":"admin",
  "updatedBy":"admin"
}
```
除 `id`/时间/操作者外，其余字段均可传空串。`status` 非法时取 `other`。

**注销倒计时规则（只有已注销才有）**：
- 仅当 `status` 为 `deleted`（已注销）时开始计时，`deregisterHours` 缺省/≤0 时按 **168 小时**处理，`deregisterDeadline = 当前时间 + hours`。
- `status` 为 `wait_del`（待注销）时**不计时**，`deregisterHours`/`deregisterDeadline` 一律为空。
- 再次保存且状态、小时数都没变，则保留原到期时间（所以剩余时间会不断减少）。
- 手动修改 `deregisterHours` 会**从当前时间重新计时**。
- 状态改为其他值（如 `wait_reg`、`using`）会清空倒计时。
- 到期由服务端每 30 秒扫描一次，自动把状态改为 `wait_reg`（待注册），并写一条「已注销满 168 小时，状态自动转为待注册」的操作记录，`deregisterHours`/`deregisterDeadline` 归零。
- 服务启动时会修正历史数据：已注销缺倒计时的补 168 小时，待注销遗留的倒计时清除。

### GET /api/accounts
查询参数（全部可选）：

| 参数 | 说明 |
|---|---|
| `keyword` | 全局模糊搜索：卡号 / 机主 / 抖音名 / UID / 抖音号 / 团队 / 主持 / 备注 |
| `cardNo` | 手机卡号模糊 |
| `ownerName` | 号卡实名人模糊 |
| `realName` | 抖音实名模糊 |
| `douyinName` | 抖音名模糊 |
| `team` | 所属团队精确匹配，`__none__` 表示未分团 |
| `status` | 状态 key，精确匹配 |
| `statusIn` | 多个状态，逗号分隔，如 `wait_del,deleted`；与 `status` 同时存在时取交集 |
| `page` | 页码，从 1 开始，默认 1 |
| `pageSize` | 每页条数，默认 50，最大 500 |
| `sort` | `default`：账号状态 → 未分团(按号卡实名人) → 团队 → 号卡实名人；`created` 最新创建在前；`deregister` 注销列表用：到期时间近的在前 |

```json
{"code":0,"data":{"list":[ {Account} ],"total":47,"page":1,"pageSize":50}}
```

### GET /api/accounts/{id}
返回 `data` 为单个 Account。不存在时 `code=2001`、HTTP 404。

### POST /api/accounts
请求体为除 `id`、时间、操作者外的 Account 字段，返回新建的 Account。
约束：`cardNo`、`douyinName`、`uid`、`douyinId` 至少一项非空；`cardNo` 全局唯一（重复返回 `code=2002`）；`team` 非空且不在团队字典中时会自动加入字典。
当 `status` 为 `using`（正在使用）或 `new`（新号）时，`uid` 与 `douyinId` **必填**（值允许与其他账号重复，不做唯一性校验）；缺少时返回 `code=2002`。

### PUT /api/accounts/{id}
请求体同上，整体覆盖可空字段，返回更新后的 Account。

### DELETE /api/accounts/{id}
返回 `data:null`。

### POST /api/accounts/batch-delete
```json
{"ids":["A00001","A00002"]}
```
返回 `{"deleted":2}`。

## 4. 账号交接

### POST /api/handovers
```json
{"ids":["A00001","A00002"],"toTeam":"二组","toHost":"小李","remark":"整组转给二组"}
```
- `toTeam`：`""` = 不修改团队；`"__none__"` = 收回为未分团；其他值 = 设置团队（不存在会自动加入团队字典）。
- `toHost`：`""` = 不修改主持；`"__none__"` = 清空主持；其他值 = 设置主持。
- 两者不能同时为 `""`（至少指定一项），否则返回 `code=2002`。
- 生成 `handover` 日志并更新账号的 team/host。返回：
```json
{"code":0,"data":{"updated":2}}
```

## 4.1 账号交接待办

用于登记“某个团队在某个日期前需要几个号”，显示在网页顶部待办栏。

### GET /api/todos
返回全部待办（未完成在前，按需要日期升序）：
```json
{"code":0,"data":{"todos":[{"id":"td00001","team":"一组","count":3,"needDate":"2026-12-10","note":"优先老号","status":"pending","createdAt":"...","createdBy":"admin","completedAt":"","completedBy":""}]}}
```

### POST /api/todos
```json
{"team":"一组","count":3,"needDate":"2026-12-10","note":"可选"}
```
- `team` 必填；`count` 1-999；`needDate` 格式 `YYYY-MM-DD`
- 返回新建的 Todo

### PUT /api/todos/{id}
```json
{"status":"done"}
```
- `done` = 标记完成，记录完成人和时间；`pending` = 恢复待办
- 返回更新后的 Todo

### DELETE /api/todos/{id}
删除待办，返回 `code=0`。

## 5. 记录（操作日志）

### GET /api/logs
查询参数：`type`（`all`/`create`/`update`/`delete`/`handover`，默认 `all`）、`keyword`（匹配卡号/机主/抖音名/详情/操作者）、`page`、`pageSize`（默认 50，最大 500）。

日志对象：
```json
{
  "id":"L00001",
  "type":"create",
  "operator":"admin",
  "accountId":"A00001",
  "accountLabel":"13900000001 / 张三",
  "detail":"新增账号：13900000001 / 张三 / 一组 / 小张",
  "createdAt":"2025-01-01T10:00:00+08:00"
}
```
返回 `{"list":[...],"total":12,"page":1,"pageSize":50}`。

### POST /api/export/styled
按勾选的表导出多 Sheet、带样式的 xlsx。请求体：
```json
{"tables":["accounts","reg","dereg"],"style":true,
 "cardNo":"","ownerName":"","realName":"","team":"","status":"",
 "tints":{"using":{"color":"#22c55e","alpha":0.1}}}
```
`tables` 可选 `accounts` / `reg` / `dereg`；`style=false` 时不带颜色；`tints` 为各状态底色（颜色 + 深浅）。

### GET /api/records/{kind}
`kind` = `dereg`（账号注销记录）或 `reg`（新增账号记录）。支持 `keyword`、`page`、`pageSize`，返回 `{"list":[{"id","date","account":{Account},...}],"total":N}`。

### PUT /api/records/{kind}/{id}
修改一条记录的快照字段（`accountPayload` 同账号），只改记录，不影响当前账号。

### DELETE /api/records/{kind}/{id}
删除一条记录。

### DELETE /api/logs/{id}（仅管理员）
删除一条操作记录，只删记录、不改账号数据；服务端日志里会留下「管理员 xxx 删除操作记录 ...」的痕迹。
返回 `data:null`；记录不存在返回 `code=2003`（HTTP 404）；非管理员返回 `code=1005`（HTTP 403）。

## 6. 团队

- `GET /api/teams` → `data:["一组","二组"]`（兼容旧客户端，只返回名称）
- `GET /api/teams/full` → `data:[{"name":"一组","leader":"小张","createdAt":"..."}]`（含主持）
- `POST /api/teams` `{"name":"三组","leader":"小王"}` → 新建团队，返回最新团队列表
- `PUT /api/teams/{旧名称}` `{"name":"新名称","leader":"新主持"}` → 改名/换主持，并同步该团队下所有账号的 `team`/`host`，返回 `{"teams":[...],"affected":N}`
- `DELETE /api/teams/{name}` → 删除团队（不影响账号上的团队字段）

## 7. 导出

### GET /api/export
参数：
- `type=accounts`（默认）| `logs`
- `format=xlsx`（默认）| `csv`
- `type=accounts` 时，其余筛选参数与 `/api/accounts` 一致（`keyword`/`cardNo`/`ownerName`/`douyinName`/`team`/`status`/`statusIn`/`sort`，不含分页）
- `type=logs` 时用 `logType=all|create|update|delete|handover` 与 `keyword`

返回 `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` 文件流，文件名 `团播账号_YYYYMMDD_HHMM.xlsx`（`format=csv` 时返回带 BOM 的 CSV）。

## 8. 备份与恢复（仅管理员）

| 接口 | 说明 |
|---|---|
| `GET /api/backup/export` | 下载当前数据库（`data\db.json` 内容） |
| `POST /api/backup/create` | 立即生成一份备份，返回 `{name, backups:[...]}` |
| `POST /api/backup/restore` | `multipart/form-data`，字段名 `file`，上传 `.json` 备份覆盖当前数据 |
| `GET /api/backups` | 备份列表：`[{name, size, time}]`，按时间倒序 |
| `GET /api/backups/{name}` | 下载指定备份 |
| `POST /api/backups/{name}/restore` | 用指定备份覆盖当前数据 |
| `DELETE /api/backups/{name}` | 删除指定备份 |

- 备份文件位于 `data\backups\`，文件名形如 `db-20260101-120000.json`，只允许 `db-*.json` 这类安全文件名。
- 恢复前会自动生成一份 `db-*-before-restore.json` 快照；恢复成功后若备份里的 `secret` 不同，**原有登录令牌全部失效，需要重新登录**。
- 上传文件必须是完整数据库 JSON（含 `users`），否则返回 `code=2002` 拒绝恢复。

## 9. 其他

### GET /api/health（免鉴权）
`{"code":0,"data":{"app":"tanbo-account","version":"1.0.0","name":"DESKTOP-XXX","time":"...","uptimeSeconds":123}}`

### 局域网发现（UDP）
向广播地址 `255.255.255.255:48888` 发送文本 `TANBO_DISCOVER_V1`，服务器回包（JSON）：
```json
{"app":"tanbo-account","name":"DESKTOP-XXX","ip":"192.168.1.50","port":19180,"version":"1.0.0"}
```
安卓端「扫描局域网服务器」使用该协议；超时 1.5 秒。

## 10. 错误码

| code | 含义 |
|---|---|
| 0 | 成功 |
| 1001 | 用户名或密码错误 |
| 1002 | 账号已停用 |
| 1003 | 尝试次数过多 |
| 1004 | 未登录 / 登录已过期（HTTP 401） |
| 1005 | 无权限（HTTP 403） |
| 2001 | 账号不存在 |
| 2002 | 参数错误 |
| 2003 | 记录不存在 |
| 9000 | 服务器内部错误 |
