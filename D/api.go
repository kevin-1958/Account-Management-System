package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	appVersion = "1.0.0"
	appName    = "tanbo-account"
)

type ctxKey string

const userCtxKey ctxKey = "tb_user"

// App 组装 HTTP 服务。
type App struct {
	cfg     Config
	store   *Store
	started time.Time
	guard   *throttle
	handler http.Handler
	mu      sync.Mutex
	srv     *http.Server
}

func NewApp(cfg Config, store *Store) *App {
	a := &App{cfg: cfg, store: store, started: time.Now(), guard: newThrottle()}
	a.handler = a.middleware(a.routes())
	return a
}

type apiResp struct {
	Code int    `json:"code"`
	Msg  string `json:"msg"`
	Data any    `json:"data"`
}

func writeJSON(w http.ResponseWriter, status, code int, msg string, data any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(apiResp{Code: code, Msg: msg, Data: data})
}

func okResp(w http.ResponseWriter, data any) { writeJSON(w, http.StatusOK, 0, "ok", data) }

func errResp(w http.ResponseWriter, status, code int, msg string) {
	writeJSON(w, status, code, msg, nil)
}

func decodeJSON(w http.ResponseWriter, r *http.Request, dst any) error {
	r.Body = http.MaxBytesReader(w, r.Body, 4<<20)
	dec := json.NewDecoder(r.Body)
	if err := dec.Decode(dst); err != nil {
		return errors.New("请求数据格式不正确")
	}
	return nil
}

func (a *App) routes() http.Handler {
	mux := http.NewServeMux()

	mux.HandleFunc("GET /api/health", a.handleHealth)
	mux.HandleFunc("POST /api/auth/login", a.handleLogin)
	mux.HandleFunc("POST /api/auth/logout", a.withAuth(a.handleLogout))
	mux.HandleFunc("GET /api/auth/me", a.withAuth(a.handleMe))
	mux.HandleFunc("POST /api/auth/password", a.withAuth(a.handlePassword))

	mux.HandleFunc("GET /api/meta", a.withAuth(a.handleMeta))
	mux.HandleFunc("GET /api/accounts", a.withAuth(a.handleListAccounts))
	mux.HandleFunc("POST /api/accounts", a.withAuth(a.handleCreateAccount))
	mux.HandleFunc("POST /api/accounts/batch-delete", a.withAuth(a.handleBatchDelete))
	mux.HandleFunc("GET /api/accounts/{id}", a.withAuth(a.handleGetAccount))
	mux.HandleFunc("PUT /api/accounts/{id}", a.withAuth(a.handleUpdateAccount))
	mux.HandleFunc("DELETE /api/accounts/{id}", a.withAuth(a.handleDeleteAccount))
	mux.HandleFunc("POST /api/handovers", a.withAuth(a.handleHandover))
	mux.HandleFunc("GET /api/logs", a.withAuth(a.handleLogs))
	mux.HandleFunc("DELETE /api/logs/{id}", a.withAuth(a.requireAdmin(a.handleDeleteLog)))
	mux.HandleFunc("GET /api/export", a.withAuth(a.handleExport))

	mux.HandleFunc("GET /api/teams", a.withAuth(a.handleTeams))
	mux.HandleFunc("GET /api/teams/full", a.withAuth(a.handleTeamsFull))
	mux.HandleFunc("POST /api/teams", a.withAuth(a.handleAddTeam))
	mux.HandleFunc("PUT /api/teams/{name}", a.withAuth(a.handleUpdateTeam))
	mux.HandleFunc("DELETE /api/teams/{name}", a.withAuth(a.handleDeleteTeam))

	// 注销 / 新增账号记录（独立快照表）
	mux.HandleFunc("POST /api/export/styled", a.withAuth(a.handleStyledExport))
	mux.HandleFunc("GET /api/records/{kind}", a.withAuth(a.handleRecords))
	mux.HandleFunc("PUT /api/records/{kind}/{id}", a.withAuth(a.handleUpdateRecord))
	mux.HandleFunc("DELETE /api/records/{kind}/{id}", a.withAuth(a.handleDeleteRecord))

	mux.HandleFunc("GET /api/users", a.withAuth(a.requireAdmin(a.handleListUsers)))
	mux.HandleFunc("POST /api/users", a.withAuth(a.requireAdmin(a.handleCreateUser)))
	mux.HandleFunc("PUT /api/users/{id}", a.withAuth(a.requireAdmin(a.handleUpdateUser)))
	mux.HandleFunc("DELETE /api/users/{id}", a.withAuth(a.requireAdmin(a.handleDeleteUser)))

	mux.HandleFunc("GET /api/stats", a.withAuth(a.handleStats))
	mux.HandleFunc("GET /api/todos", a.withAuth(a.handleTodos))
	mux.HandleFunc("POST /api/todos", a.withAuth(a.handleCreateTodo))
	mux.HandleFunc("PUT /api/todos/{id}", a.withAuth(a.handleUpdateTodo))
	mux.HandleFunc("DELETE /api/todos/{id}", a.withAuth(a.handleDeleteTodo))
	mux.HandleFunc("GET /api/qr", a.handleQR)
	mux.HandleFunc("GET /download/android", a.handleAndroidDownload)

	mux.HandleFunc("GET /api/backup/export", a.withAuth(a.requireAdmin(a.handleBackupExport)))
	mux.HandleFunc("POST /api/backup/create", a.withAuth(a.requireAdmin(a.handleBackupCreate)))
	mux.HandleFunc("POST /api/backup/restore", a.withAuth(a.requireAdmin(a.handleBackupRestoreUpload)))
	mux.HandleFunc("GET /api/backups", a.withAuth(a.requireAdmin(a.handleBackupList)))
	mux.HandleFunc("GET /api/backups/{name}", a.withAuth(a.requireAdmin(a.handleBackupDownload)))
	mux.HandleFunc("POST /api/backups/{name}/restore", a.withAuth(a.requireAdmin(a.handleBackupRestoreFile)))
	mux.HandleFunc("DELETE /api/backups/{name}", a.withAuth(a.requireAdmin(a.handleBackupDelete)))

	mux.HandleFunc("/", a.handleStatic)
	return mux
}

// ---------- 中间件 ----------

const contentSecurityPolicy = "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self'; connect-src 'self'; font-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'"

func (a *App) setSecurityHeaders(w http.ResponseWriter) {
	h := w.Header()
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("X-Frame-Options", "DENY")
	h.Set("Referrer-Policy", "no-referrer")
	h.Set("Permissions-Policy", "geolocation=(), camera=(), microphone=()")
	h.Set("Cross-Origin-Opener-Policy", "same-origin")
	h.Set("Cross-Origin-Resource-Policy", "same-origin")
	h.Set("Content-Security-Policy", contentSecurityPolicy)
	if a.cfg.TLS {
		h.Set("Strict-Transport-Security", "max-age=31536000")
	}
}

func (a *App) middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		a.setSecurityHeaders(w)
		if strings.HasPrefix(r.URL.Path, "/api/") {
			w.Header().Set("Cache-Control", "no-store")
		}
		defer func() {
			if rec := recover(); rec != nil {
				logf("panic: %v\n%s", rec, stack())
				errResp(w, http.StatusInternalServerError, 9000, "服务器内部错误")
			}
			if !strings.HasPrefix(r.URL.Path, "/api/") || r.URL.Path == "/api/health" {
				return
			}
			logf("%s %s %s %.0fms", clientIP(r), r.Method, r.URL.RequestURI(), float64(time.Since(start).Milliseconds()))
		}()

		if a.handleCORS(w, r) {
			return
		}
		// 非 GET 的 API 请求做 Origin 校验，挡住跨站提交
		if strings.HasPrefix(r.URL.Path, "/api/") && r.Method != http.MethodGet && r.Method != http.MethodHead && r.Method != http.MethodOptions {
			if origin := r.Header.Get("Origin"); origin != "" {
				u, err := url.Parse(origin)
				if err != nil || (u.Host != r.Host && !a.originAllowed(origin)) {
					errResp(w, http.StatusForbidden, 1005, "跨站请求被拒绝")
					return
				}
			}
		}
		if strings.HasPrefix(r.URL.Path, "/api/") {
			limit := int64(2 << 20)
			if strings.HasPrefix(r.URL.Path, "/api/backup/restore") {
				limit = 32 << 20
			}
			r.Body = http.MaxBytesReader(w, r.Body, limit)
		}
		next.ServeHTTP(w, r)
	})
}

func (a *App) originAllowed(origin string) bool {
	for _, o := range a.cfg.AllowOrigins {
		if o != "*" && strings.EqualFold(o, origin) {
			return true
		}
	}
	return false
}

func (a *App) handleCORS(w http.ResponseWriter, r *http.Request) bool {
	origin := r.Header.Get("Origin")
	if origin == "" {
		return false
	}
	// 不再支持 "*"：只在明确配置的来源上放开，且不发送 credentials
	if a.originAllowed(origin) {
		w.Header().Set("Access-Control-Allow-Origin", origin)
		w.Header().Set("Vary", "Origin")
		w.Header().Set("Access-Control-Allow-Headers", "Content-Type, Authorization, X-Requested-With")
		w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
		w.Header().Set("Access-Control-Max-Age", "86400")
	}
	if r.Method == http.MethodOptions {
		w.WriteHeader(http.StatusNoContent)
		return true
	}
	return false
}

func (a *App) withAuth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		token := bearerToken(r)
		if token == "" {
			errResp(w, http.StatusUnauthorized, 1004, "未登录或登录已过期")
			return
		}
		info, ok := a.store.verifyToken(token)
		if !ok {
			errResp(w, http.StatusUnauthorized, 1004, "未登录或登录已过期")
			return
		}
		u, found := a.store.UserByID(info.UserID)
		if !found || u.Disabled || info.Version != u.TokenVersion {
			errResp(w, http.StatusUnauthorized, 1004, "登录状态已失效，请重新登录")
			return
		}
		next(w, r.WithContext(context.WithValue(r.Context(), userCtxKey, u)))
	}
}

func (a *App) requireAdmin(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		u := currentUser(r)
		if u == nil || u.Role != "admin" {
			errResp(w, http.StatusForbidden, 1005, "需要管理员权限")
			return
		}
		next(w, r)
	}
}

func bearerToken(r *http.Request) string {
	h := r.Header.Get("Authorization")
	if strings.HasPrefix(strings.ToLower(h), "bearer ") {
		return strings.TrimSpace(h[7:])
	}
	return ""
}

func currentUser(r *http.Request) *User {
	if u, ok := r.Context().Value(userCtxKey).(User); ok {
		return &u
	}
	return nil
}

func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

// ---------- 鉴权 ----------

func publicUser(u User) map[string]any {
	return map[string]any{
		"id":        u.ID,
		"username":  u.Username,
		"name":      u.Name,
		"role":      u.Role,
		"disabled":  u.Disabled,
		"createdAt": u.CreatedAt,
	}
}

func (a *App) handleLogin(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Username string `json:"username"`
		Password string `json:"password"`
		Device   string `json:"device"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	req.Username = strings.TrimSpace(req.Username)
	ip := clientIP(r)
	if wait := a.guard.allow(ip); wait > 0 {
		errResp(w, http.StatusTooManyRequests, 1003, fmt.Sprintf("尝试次数过多，请 %d 秒后再试", int(wait.Seconds())+1))
		return
	}
	u, found := a.store.FindUser(req.Username)
	if !found || req.Password == "" || !checkPassword(u, req.Password) {
		a.guard.fail(ip)
		logf("登录失败 user=%s ip=%s", req.Username, ip)
		errResp(w, http.StatusUnauthorized, 1001, "用户名或密码错误")
		return
	}
	if u.Disabled {
		errResp(w, http.StatusForbidden, 1002, "账号已停用")
		return
	}
	a.guard.reset(ip)
	token, exp := a.store.signToken(u.ID, u.TokenVersion, a.cfg.SessionDays)
	logf("登录成功 user=%s device=%s ip=%s", u.Username, req.Device, ip)
	okResp(w, map[string]any{
		"token":    token,
		"expireAt": exp.Format(time.RFC3339),
		"user":     publicUser(u),
	})
}

func (a *App) handleLogout(w http.ResponseWriter, r *http.Request) {
	a.store.Write(func(db *DB) error {
		appendLog(db, "logout", currentUser(r).Username, "", "", "退出登录")
		return nil
	})
	okResp(w, nil)
}

func (a *App) handleMe(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	okResp(w, map[string]any{"user": publicUser(*u)})
}

func (a *App) handlePassword(w http.ResponseWriter, r *http.Request) {
	var req struct {
		OldPassword string `json:"oldPassword"`
		NewPassword string `json:"newPassword"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	u := currentUser(r)
	if !validPassword(req.NewPassword) {
		errResp(w, http.StatusBadRequest, 2002, "新密码需 8-64 位，且同时包含字母和数字")
		return
	}
	if !checkPassword(*u, req.OldPassword) {
		errResp(w, http.StatusBadRequest, 1001, "原密码不正确")
		return
	}
	salt := randomHex(16)
	newVersion := 0
	err := a.store.Write(func(db *DB) error {
		for i := range db.Users {
			if db.Users[i].ID == u.ID {
				db.Users[i].Salt = salt
				db.Users[i].Hash = hashPassword(req.NewPassword, salt)
				db.Users[i].TokenVersion++
				newVersion = db.Users[i].TokenVersion
				return nil
			}
		}
		return errors.New("用户不存在")
	})
	if err != nil {
		errResp(w, http.StatusInternalServerError, 9000, err.Error())
		return
	}
	token, exp := a.store.signToken(u.ID, newVersion, a.cfg.SessionDays)
	okResp(w, map[string]any{"token": token, "expireAt": exp.Format(time.RFC3339)})
}

// ---------- 元数据 ----------

func (a *App) handleMeta(w http.ResponseWriter, r *http.Request) {
	scheme := "http"
	if a.cfg.TLS {
		scheme = "https"
	}
	okResp(w, map[string]any{
		"title":    a.cfg.Title,
		"version":  appVersion,
		"lanUrl":   scheme + "://" + primaryLocalIP() + ":" + strconv.Itoa(a.cfg.Port),
		"teams":    a.store.Teams(),
		"hosts":    a.store.Hosts(),
		"sources":  a.store.Sources(),
		"statuses": StatusList,
	})
}

func (a *App) handleStats(w http.ResponseWriter, r *http.Request) {
	okResp(w, a.store.Stats())
}

// ---------- 账号 ----------

type accountPayload struct {
	CardNo     string `json:"cardNo"`
	OwnerName  string `json:"ownerName"`
	Source     string `json:"source"`
	Location   string `json:"location"`
	RealName   string `json:"realName"`
	DouyinName string `json:"douyinName"`
	UID        string `json:"uid"`
	DouyinID   string `json:"douyinId"`
	Guild      string `json:"guild"`
	Status     string `json:"status"`
	Team       string `json:"team"`
	Host       string `json:"host"`
	Remark     string `json:"remark"`
	// 抖音实名「需更换实名」标记
	RealNameNeedChange bool `json:"realNameNeedChange"`
	// 注销倒计时（小时）；状态为已注销时生效，缺省 168
	DeregisterHours int `json:"deregisterHours"`
}

func (p accountPayload) normalized() accountPayload {
	p.CardNo = strings.TrimSpace(p.CardNo)
	p.OwnerName = cleanOwnerName(p.OwnerName)
	p.Source = strings.TrimSpace(p.Source)
	p.Location = strings.TrimSpace(p.Location)
	p.RealName = strings.TrimSpace(p.RealName)
	p.DouyinName = strings.TrimSpace(p.DouyinName)
	p.UID = strings.TrimSpace(p.UID)
	p.DouyinID = strings.TrimSpace(p.DouyinID)
	p.Guild = strings.TrimSpace(p.Guild)
	p.Team = strings.TrimSpace(p.Team)
	p.Host = strings.TrimSpace(p.Host)
	p.Remark = strings.TrimSpace(p.Remark)
	p.Status = strings.TrimSpace(p.Status)
	if p.Status == "" {
		p.Status = "other"
	}
	if p.DeregisterHours < 0 {
		p.DeregisterHours = 0
	}
	if p.DeregisterHours > 8760 {
		p.DeregisterHours = 8760
	}
	return p
}

// isDeregisterStatus 只有「已注销」才有剩余注销倒计时；待注销只是待办状态。
func isDeregisterStatus(status string) bool {
	return status == "deleted"
}

// applyDeregister 维护注销倒计时：
//   - 状态不在待注销/已注销 → 清空倒计时
//   - 首次进入该区间、或手动改了小时数 → 从现在起重新计时
//   - 其余情况保留原截止时间（所以剩余时间会随时间减少）
func applyDeregister(acc *Account, old *Account, nowT time.Time) {
	if !isDeregisterStatus(acc.Status) {
		acc.DeregisterHours = 0
		acc.DeregisterDeadline = ""
		return
	}
	if acc.DeregisterHours <= 0 {
		acc.DeregisterHours = 168
	}
	renew := acc.DeregisterDeadline == "" || old == nil || !isDeregisterStatus(old.Status) ||
		old.DeregisterHours != acc.DeregisterHours
	if renew {
		acc.DeregisterDeadline = nowT.Add(time.Duration(acc.DeregisterHours) * time.Hour).Format(time.RFC3339)
	}
}

func hasControlChars(s string, allowNewline bool) bool {
	for _, r := range s {
		if r < 32 {
			if allowNewline && (r == '\n' || r == '\t' || r == '\r') {
				continue
			}
			return true
		}
	}
	return false
}

func (p accountPayload) validate() string {
	if p.CardNo == "" && p.DouyinName == "" && p.UID == "" && p.DouyinID == "" {
		return "请至少填写手机卡号或抖音信息"
	}
	if _, ok := statusOrder[p.Status]; !ok {
		return "账号状态不合法"
	}
	limits := map[string]struct {
		v    string
		max  int
		nl   bool
	}{
		"手机卡号":  {p.CardNo, 40, false},
		"号卡实名人": {p.OwnerName, 40, false},
		"来源":    {p.Source, 60, false},
		"位置":    {p.Location, 60, false},
		"抖音实名":  {p.RealName, 60, false},
		"抖音名":   {p.DouyinName, 80, false},
		"UID":   {p.UID, 60, false},
		"抖音号":   {p.DouyinID, 60, false},
		"公会":    {p.Guild, 60, false},
		"所属团队":  {p.Team, 40, false},
		"账号主持":  {p.Host, 40, false},
		"备注":    {p.Remark, 500, true},
	}
	for label, lim := range limits {
		if len([]rune(lim.v)) > lim.max {
			return label + " 过长"
		}
		if hasControlChars(lim.v, lim.nl) {
			return label + " 含有非法字符"
		}
	}
	// 新号 / 正在使用：必须提供抖音号与 UID（允许与其他账号重复）
	if p.Status == "using" || p.Status == "new" {
		if p.DouyinID == "" {
			return "状态为「新号 / 正在使用」时必须填写抖音号"
		}
		if p.UID == "" {
			return "状态为「新号 / 正在使用」时必须填写 UID"
		}
	}
	return ""
}

func (a *App) findAccountIndex(db *DB, id string) int {
	for i := range db.Accounts {
		if db.Accounts[i].ID == id {
			return i
		}
	}
	return -1
}

func (a *App) cardNoExists(db *DB, cardNo, exceptID string) bool {
	if cardNo == "" {
		return false
	}
	for i := range db.Accounts {
		if db.Accounts[i].ID == exceptID {
			continue
		}
		if strings.EqualFold(db.Accounts[i].CardNo, cardNo) {
			return true
		}
	}
	return false
}

func (a *App) handleListAccounts(w http.ResponseWriter, r *http.Request) {
	q := accountQueryFrom(r)
	list, total := a.store.QueryAccounts(q)
	if list == nil {
		list = []Account{}
	}
	okResp(w, map[string]any{
		"list":     list,
		"total":    total,
		"page":     maxInt(q.Page, 1),
		"pageSize": clampedPageSize(q.PageSize),
	})
}

func accountQueryFrom(r *http.Request) AccountQuery {
	v := r.URL.Query()
	var statusIn []string
	if raw := strings.TrimSpace(v.Get("statusIn")); raw != "" {
		for _, s := range strings.Split(raw, ",") {
			s = strings.TrimSpace(s)
			if s != "" {
				statusIn = append(statusIn, s)
			}
		}
	}
	return AccountQuery{
		Keyword:    strings.TrimSpace(v.Get("keyword")),
		CardNo:     strings.TrimSpace(v.Get("cardNo")),
		OwnerName:  strings.TrimSpace(v.Get("ownerName")),
		RealName:   strings.TrimSpace(v.Get("realName")),
		DouyinName: strings.TrimSpace(v.Get("douyinName")),
		Team:       strings.TrimSpace(v.Get("team")),
		Status:     strings.TrimSpace(v.Get("status")),
		StatusIn:   statusIn,
		Page:       atoiDefault(v.Get("page"), 1),
		PageSize:   clampedPageSize(atoiDefault(v.Get("pageSize"), 50)),
		Sort:       v.Get("sort"),
	}
}

func (a *App) handleGetAccount(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	acc, found := a.store.GetAccount(id)
	if !found {
		errResp(w, http.StatusNotFound, 2001, "账号不存在")
		return
	}
	okResp(w, acc)
}

func (a *App) handleCreateAccount(w http.ResponseWriter, r *http.Request) {
	var p accountPayload
	if err := decodeJSON(w, r, &p); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	p = p.normalized()
	if msg := p.validate(); msg != "" {
		errResp(w, http.StatusBadRequest, 2002, msg)
		return
	}
	u := currentUser(r)
	var created Account
	err := a.store.Write(func(db *DB) error {
		if a.cardNoExists(db, p.CardNo, "") {
			return errors.New("手机卡号已存在：" + p.CardNo)
		}
		nowT := time.Now()
		nowStr := nowT.Format(time.RFC3339)
		created = Account{
			ID: newID(db, "A"), CardNo: p.CardNo, OwnerName: p.OwnerName, Source: p.Source,
			Location: p.Location, RealName: p.RealName, DouyinName: p.DouyinName, UID: p.UID,
			DouyinID: p.DouyinID, Guild: p.Guild, Status: p.Status, Team: p.Team, Host: p.Host,
			Remark: p.Remark, CreatedAt: nowStr, UpdatedAt: nowStr, CreatedBy: u.Username, UpdatedBy: u.Username,
			DeregisterHours: p.DeregisterHours, RealNameNeedChange: p.RealNameNeedChange,
		}
		applyDeregister(&created, nil, nowT)
		db.Accounts = append(db.Accounts, created)
		if created.Team != "" && !teamExists(db, created.Team) {
			db.Teams = append(db.Teams, Team{Name: created.Team, CreatedAt: nowStr})
		}
		detail := fmt.Sprintf("新增账号：%s / 号卡实名人 %s / 团队 %s / 主持 %s",
			fallback(created.CardNo, created.DouyinName), fallback(ownerDisplay(created.OwnerName), "—"),
			fallback(created.Team, "未分团"), fallback(created.Host, "—"))
		if created.DeregisterDeadline != "" {
			detail += fmt.Sprintf("（注销倒计时 %d 小时）", created.DeregisterHours)
		}
		appendLog(db, "create", u.Username, created.ID, created.Label(), detail)
		return nil
	})
	if err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	okResp(w, created)
}

func (a *App) handleUpdateAccount(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	var p accountPayload
	if err := decodeJSON(w, r, &p); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	p = p.normalized()
	if msg := p.validate(); msg != "" {
		errResp(w, http.StatusBadRequest, 2002, msg)
		return
	}
	u := currentUser(r)
	var updated Account
	err := a.store.Write(func(db *DB) error {
		idx := a.findAccountIndex(db, id)
		if idx < 0 {
			return errors.New("账号不存在")
		}
		if a.cardNoExists(db, p.CardNo, id) {
			return errors.New("手机卡号已存在：" + p.CardNo)
		}
		old := db.Accounts[idx]
		acc := old
		acc.CardNo, acc.OwnerName, acc.Source, acc.Location = p.CardNo, p.OwnerName, p.Source, p.Location
		acc.RealName, acc.DouyinName, acc.UID, acc.DouyinID = p.RealName, p.DouyinName, p.UID, p.DouyinID
		acc.Guild, acc.Status, acc.Team, acc.Host = p.Guild, p.Status, p.Team, p.Host
		acc.Remark = p.Remark
		acc.RealNameNeedChange = p.RealNameNeedChange
		acc.DeregisterHours = p.DeregisterHours
		nowT := time.Now()
		applyDeregister(&acc, &old, nowT)
		acc.UpdatedAt = nowT.Format(time.RFC3339)
		acc.UpdatedBy = u.Username
		db.Accounts[idx] = acc
		updated = acc
		if acc.Team != "" && !teamExists(db, acc.Team) {
			db.Teams = append(db.Teams, Team{Name: acc.Team, CreatedAt: acc.UpdatedAt})
		}
		// 状态流转生成两张独立记录表：
		// 已注销 → 新号/正在使用/待实名/待注册：算注销成功
		// 已注销/待注册/待实名 → 新号/正在使用：算新增账号
		if old.Status != acc.Status {
			if old.Status == "deleted" && (acc.Status == "new" || acc.Status == "using" || acc.Status == "wait_real" || acc.Status == "wait_reg") {
				date := nowT
				start := nowT
				if t, err := time.Parse(time.RFC3339, old.DeregisterDeadline); err == nil {
					if t.Before(nowT) {
						date = t
					}
					start = t
					if old.DeregisterHours > 0 {
						start = t.Add(-time.Duration(old.DeregisterHours) * time.Hour)
					}
				}
				if !deregRecordForCycle(db, old.ID, start) {
					appendDeregRecord(db, old, date, u.Username)
				}
			}
			if (acc.Status == "new" || acc.Status == "using") && (old.Status == "deleted" || old.Status == "wait_reg" || old.Status == "wait_real") {
				appendRegisterRecord(db, acc, nowT, u.Username)
			}
		}
		changed := diffFields(old, acc)
		detail := "修改账号：" + acc.Label()
		if len(changed) > 0 {
			detail += "，字段：" + strings.Join(changed, "、")
		}
		if acc.DeregisterDeadline != "" && old.DeregisterDeadline != acc.DeregisterDeadline {
			detail += fmt.Sprintf("（注销倒计时 %d 小时，至 %s）", acc.DeregisterHours, formatTime(acc.DeregisterDeadline))
		}
		appendLog(db, "update", u.Username, acc.ID, acc.Label(), detail)
		return nil
	})
	if err != nil {
		status := http.StatusBadRequest
		if strings.Contains(err.Error(), "不存在") {
			status = http.StatusNotFound
		}
		errResp(w, status, 2001, err.Error())
		return
	}
	okResp(w, updated)
}

func (a *App) handleDeleteAccount(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	u := currentUser(r)
	err := a.store.Write(func(db *DB) error {
		idx := a.findAccountIndex(db, id)
		if idx < 0 {
			return errors.New("账号不存在")
		}
		acc := db.Accounts[idx]
		db.Accounts = append(db.Accounts[:idx], db.Accounts[idx+1:]...)
		appendLog(db, "delete", u.Username, acc.ID, acc.Label(), "删除账号："+acc.Label())
		return nil
	})
	if err != nil {
		errResp(w, http.StatusNotFound, 2001, err.Error())
		return
	}
	okResp(w, nil)
}

func (a *App) handleBatchDelete(w http.ResponseWriter, r *http.Request) {
	var req struct {
		IDs []string `json:"ids"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	if len(req.IDs) == 0 {
		errResp(w, http.StatusBadRequest, 2002, "请选择要删除的账号")
		return
	}
	u := currentUser(r)
	set := map[string]bool{}
	for _, id := range req.IDs {
		set[id] = true
	}
	deleted := 0
	err := a.store.Write(func(db *DB) error {
		kept := make([]Account, 0, len(db.Accounts))
		for _, acc := range db.Accounts {
			if set[acc.ID] {
				appendLog(db, "delete", u.Username, acc.ID, acc.Label(), "批量删除账号："+acc.Label())
				deleted++
				continue
			}
			kept = append(kept, acc)
		}
		db.Accounts = kept
		return nil
	})
	if err != nil {
		errResp(w, http.StatusInternalServerError, 9000, err.Error())
		return
	}
	okResp(w, map[string]any{"deleted": deleted})
}

// ---------- 账号交接 ----------

func (a *App) handleHandover(w http.ResponseWriter, r *http.Request) {
	var req struct {
		IDs    []string `json:"ids"`
		ToTeam string   `json:"toTeam"`
		ToHost string   `json:"toHost"`
		Remark string   `json:"remark"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	toTeam := strings.TrimSpace(req.ToTeam)
	toHost := strings.TrimSpace(req.ToHost)
	remark := strings.TrimSpace(req.Remark)
	clearTeam := toTeam == "__none__"
	clearHost := toHost == "__none__"
	if len(req.IDs) == 0 {
		errResp(w, http.StatusBadRequest, 2002, "请选择要交接的账号")
		return
	}
	if toTeam == "" && toHost == "" {
		errResp(w, http.StatusBadRequest, 2002, "请选择目标团队或目标主持")
		return
	}
	u := currentUser(r)
	updated := 0
	err := a.store.Write(func(db *DB) error {
		if toTeam != "" && !clearTeam && !teamExists(db, toTeam) {
			db.Teams = append(db.Teams, Team{Name: toTeam, CreatedAt: now()})
		}
		for _, id := range req.IDs {
			idx := a.findAccountIndex(db, id)
			if idx < 0 {
				continue
			}
			acc := db.Accounts[idx]
			fromTeam := fallback(acc.Team, "未分团")
			fromHost := fallback(acc.Host, "—")
			if toTeam != "" {
				if clearTeam {
					acc.Team = ""
				} else {
					acc.Team = toTeam
				}
			}
			if toHost != "" {
				if clearHost {
					acc.Host = ""
				} else {
					acc.Host = toHost
				}
			}
			acc.UpdatedAt = now()
			acc.UpdatedBy = u.Username
			db.Accounts[idx] = acc
			updated++
			detail := fmt.Sprintf("账号交接：%s / %s → %s / %s", fromTeam, fromHost,
				fallback(acc.Team, "未分团"), fallback(acc.Host, "—"))
			if remark != "" {
				detail += "（备注：" + remark + "）"
			}
			appendLog(db, "handover", u.Username, acc.ID, acc.Label(), detail)
		}
		if updated == 0 {
			return errors.New("所选账号不存在")
		}
		return nil
	})
	if err != nil {
		errResp(w, http.StatusBadRequest, 2001, err.Error())
		return
	}
	okResp(w, map[string]any{"updated": updated})
}

// ---------- 记录 ----------

func (a *App) handleLogs(w http.ResponseWriter, r *http.Request) {
	v := r.URL.Query()
	q := LogQuery{
		Type:     v.Get("type"),
		Keyword:  strings.TrimSpace(v.Get("keyword")),
		Page:     atoiDefault(v.Get("page"), 1),
		PageSize: clampedPageSize(atoiDefault(v.Get("pageSize"), 50)),
	}
	list, total := a.store.QueryLogs(q)
	if list == nil {
		list = []LogEntry{}
	}
	okResp(w, map[string]any{"list": list, "total": total, "page": maxInt(q.Page, 1), "pageSize": q.PageSize})
}

// handleDeleteLog 管理员删除一条操作记录（只删记录，不改账号数据）。
func (a *App) handleDeleteLog(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	u := currentUser(r)
	var removed LogEntry
	err := a.store.Write(func(db *DB) error {
		idx := -1
		for i := range db.Logs {
			if db.Logs[i].ID == id {
				idx = i
				break
			}
		}
		if idx < 0 {
			return errors.New("记录不存在")
		}
		removed = db.Logs[idx]
		db.Logs = append(db.Logs[:idx], db.Logs[idx+1:]...)
		return nil
	})
	if err != nil {
		errResp(w, http.StatusNotFound, 2003, err.Error())
		return
	}
	logf("管理员 %s 删除操作记录 %s：%s", u.Username, removed.ID, removed.Detail)
	okResp(w, nil)
}

// ---------- 导出 ----------

func (a *App) handleExport(w http.ResponseWriter, r *http.Request) {
	v := r.URL.Query()
	kind := v.Get("type")
	if kind == "" {
		kind = "accounts"
	}
	format := v.Get("format")
	if format == "" {
		format = "xlsx"
	}
	stamp := time.Now().Format("20060102_1504")
	operator := currentUser(r).Username
	_ = operator

	if kind == "logs" {
		q := LogQuery{
			Type:    v.Get("logType"),
			Keyword: strings.TrimSpace(v.Get("keyword")),
		}
		if q.Type == "" {
			q.Type = v.Get("type2")
		}
		rows := a.store.AllLogs(q)
		if format == "csv" {
			writeDownload(w, "团播操作记录_"+stamp+".csv", "text/csv; charset=utf-8", withBOM(logsCSV(rows)))
			return
		}
		data, err := logsXLSX(rows)
		if err != nil {
			errResp(w, http.StatusInternalServerError, 9000, err.Error())
			return
		}
		writeDownload(w, "团播操作记录_"+stamp+".xlsx", xlsxMime, data)
		return
	}

	if kind == "dereg-records" || kind == "register-records" {
		recKind := "dereg"
		filePrefix := "团播账号注销记录_"
		if kind == "register-records" {
			recKind = "reg"
			filePrefix = "团播新增账号记录_"
		}
		recs := a.store.QueryRecords(recKind, strings.TrimSpace(v.Get("keyword")))
		if format == "csv" {
			writeDownload(w, filePrefix+stamp+".csv", "text/csv; charset=utf-8", withBOM(recordsCSV(recs)))
			return
		}
		data, err := recordsXLSX(recs)
		if err != nil {
			errResp(w, http.StatusInternalServerError, 9000, err.Error())
			return
		}
		writeDownload(w, filePrefix+stamp+".xlsx", xlsxMime, data)
		return
	}

	rows := a.store.AllAccounts(accountQueryFrom(r))
	if format == "csv" {
		writeDownload(w, "团播账号_"+stamp+".csv", "text/csv; charset=utf-8", withBOM(accountsCSV(rows)))
		return
	}
	data, err := accountsXLSX(rows)
	if err != nil {
		errResp(w, http.StatusInternalServerError, 9000, err.Error())
		return
	}
	writeDownload(w, "团播账号_"+stamp+".xlsx", xlsxMime, data)
}

// ---------- 注销 / 新增账号记录 ----------

func validRecordKind(kind string) bool { return kind == "dereg" || kind == "reg" }

func (a *App) handleRecords(w http.ResponseWriter, r *http.Request) {
	kind := r.PathValue("kind")
	if !validRecordKind(kind) {
		errResp(w, http.StatusBadRequest, 2002, "未知记录类型")
		return
	}
	v := r.URL.Query()
	keyword := strings.TrimSpace(v.Get("keyword"))
	page := maxInt(atoiDefault(v.Get("page"), 1), 1)
	size := clampedPageSize(atoiDefault(v.Get("pageSize"), 50))
	all := a.store.QueryRecords(kind, keyword)
	total := len(all)
	start := (page - 1) * size
	if start > total {
		start = total
	}
	end := start + size
	if end > total {
		end = total
	}
	list := all[start:end]
	if list == nil {
		list = []AcctRecord{}
	}
	okResp(w, map[string]any{"list": list, "total": total, "page": page, "pageSize": size})
}

func (a *App) handleUpdateRecord(w http.ResponseWriter, r *http.Request) {
	kind := r.PathValue("kind")
	if !validRecordKind(kind) {
		errResp(w, http.StatusBadRequest, 2002, "未知记录类型")
		return
	}
	id := r.PathValue("id")
	var p accountPayload
	if err := decodeJSON(w, r, &p); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	u := currentUser(r)
	err := a.store.Write(func(db *DB) error {
		list := recordsOf(db, kind)
		idx := -1
		for i := range *list {
			if (*list)[i].ID == id {
				idx = i
				break
			}
		}
		if idx < 0 {
			return errors.New("记录不存在")
		}
		acc := &(*list)[idx].Account
		acc.CardNo = p.CardNo
		acc.OwnerName = cleanOwnerName(p.OwnerName)
		acc.Source = p.Source
		acc.Location = p.Location
		acc.RealName = p.RealName
		acc.RealNameNeedChange = p.RealNameNeedChange
		acc.DouyinName = p.DouyinName
		acc.UID = p.UID
		acc.DouyinID = p.DouyinID
		acc.Guild = p.Guild
		acc.Status = p.Status
		acc.Team = p.Team
		acc.Host = p.Host
		acc.Remark = p.Remark
		acc.UpdatedAt = now()
		acc.UpdatedBy = u.Username
		return nil
	})
	if err != nil {
		errResp(w, http.StatusNotFound, 2003, err.Error())
		return
	}
	okResp(w, nil)
}

func (a *App) handleDeleteRecord(w http.ResponseWriter, r *http.Request) {
	kind := r.PathValue("kind")
	if !validRecordKind(kind) {
		errResp(w, http.StatusBadRequest, 2002, "未知记录类型")
		return
	}
	id := r.PathValue("id")
	err := a.store.Write(func(db *DB) error {
		list := recordsOf(db, kind)
		out := make([]AcctRecord, 0, len(*list))
		found := false
		for _, rec := range *list {
			if rec.ID == id {
				found = true
				continue
			}
			out = append(out, rec)
		}
		if !found {
			return errors.New("记录不存在")
		}
		*list = out
		return nil
	})
	if err != nil {
		errResp(w, http.StatusNotFound, 2003, err.Error())
		return
	}
	okResp(w, nil)
}

// ---------- 样式化导出 ----------

type styledExportReq struct {
	Tables     []string            `json:"tables"`
	CardNo     string              `json:"cardNo"`
	OwnerName  string              `json:"ownerName"`
	RealName   string              `json:"realName"`
	DouyinName string              `json:"douyinName"`
	Team       string              `json:"team"`
	Status     string              `json:"status"`
	Keyword    string              `json:"keyword"`
	Tints      map[string]tintSpec `json:"tints"`
	Style      bool                `json:"style"`
}

func (a *App) handleStyledExport(w http.ResponseWriter, r *http.Request) {
	var req styledExportReq
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	want := map[string]bool{}
	for _, t := range req.Tables {
		want[t] = true
	}
	if len(want) == 0 {
		want["accounts"] = true
	}
	var sheets []SheetSpec
	if want["accounts"] {
		q := AccountQuery{
			CardNo: strings.TrimSpace(req.CardNo), OwnerName: strings.TrimSpace(req.OwnerName),
			RealName: strings.TrimSpace(req.RealName), DouyinName: strings.TrimSpace(req.DouyinName),
			Team: strings.TrimSpace(req.Team), Status: strings.TrimSpace(req.Status),
			Keyword: strings.TrimSpace(req.Keyword),
		}
		rows := a.store.AllAccounts(q)
		sheets = append(sheets, styledAccountSheet(rows, req.Tints, req.Style))
	}
	if want["reg"] {
		sheets = append(sheets, styledRecordSheet("新增账号记录", a.store.QueryRecords("reg", ""), req.Tints, req.Style))
	}
	if want["dereg"] {
		sheets = append(sheets, styledRecordSheet("账号注销记录", a.store.QueryRecords("dereg", ""), req.Tints, req.Style))
	}
	data, err := buildStyledWorkbook(sheets)
	if err != nil {
		errResp(w, http.StatusInternalServerError, 9000, err.Error())
		return
	}
	name := "团播账号导出_" + time.Now().Format("20060102_1504") + ".xlsx"
	writeDownload(w, name, xlsxMime, data)
}

// ---------- 备份 / 恢复 ----------

func (a *App) handleBackupExport(w http.ResponseWriter, r *http.Request) {
	data, err := a.store.DBJSON()
	if err != nil {
		errResp(w, http.StatusInternalServerError, 9000, err.Error())
		return
	}
	name := "团播账号_备份_" + time.Now().Format("20060102-150405") + ".json"
	writeDownload(w, name, "application/json; charset=utf-8", data)
}

func (a *App) handleBackupCreate(w http.ResponseWriter, r *http.Request) {
	name, err := a.store.CreateSnapshot("manual")
	if err != nil {
		errResp(w, http.StatusInternalServerError, 9000, err.Error())
		return
	}
	okResp(w, map[string]any{"name": name, "backups": a.store.ListBackups()})
}

func (a *App) handleBackupList(w http.ResponseWriter, r *http.Request) {
	okResp(w, a.store.ListBackups())
}

func (a *App) handleBackupDownload(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	p, ok := a.store.BackupPath(name)
	if !ok {
		errResp(w, http.StatusNotFound, 2003, "备份文件不存在")
		return
	}
	data, err := os.ReadFile(p)
	if err != nil {
		errResp(w, http.StatusInternalServerError, 9000, "读取备份失败")
		return
	}
	writeDownload(w, name, "application/json; charset=utf-8", data)
}

func (a *App) handleBackupRestoreFile(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	p, ok := a.store.BackupPath(name)
	if !ok {
		errResp(w, http.StatusNotFound, 2003, "备份文件不存在")
		return
	}
	if err := a.store.RestoreFile(p); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	logf("从备份恢复完成：%s（操作者 %s）", name, currentUser(r).Username)
	okResp(w, map[string]any{"name": name, "relogin": true})
}

func (a *App) handleBackupRestoreUpload(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, 64<<20)
	if err := r.ParseMultipartForm(64 << 20); err != nil {
		errResp(w, http.StatusBadRequest, 2002, "上传失败："+err.Error())
		return
	}
	f, header, err := r.FormFile("file")
	if err != nil {
		errResp(w, http.StatusBadRequest, 2002, "请选择要恢复的备份文件")
		return
	}
	defer f.Close()
	data, err := io.ReadAll(io.LimitReader(f, 64<<20))
	if err != nil {
		errResp(w, http.StatusBadRequest, 2002, "读取上传文件失败")
		return
	}
	if len(data) == 0 {
		errResp(w, http.StatusBadRequest, 2002, "文件是空的")
		return
	}
	if err := a.store.Restore(data); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	logf("从上传文件恢复完成：%s（%d 字节，操作者 %s）", header.Filename, len(data), currentUser(r).Username)
	okResp(w, map[string]any{"relogin": true})
}

func (a *App) handleBackupDelete(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	if err := a.store.DeleteBackup(name); err != nil {
		errResp(w, http.StatusBadRequest, 2003, err.Error())
		return
	}
	okResp(w, a.store.ListBackups())
}

// ---------- 团队 ----------

func (a *App) handleTeams(w http.ResponseWriter, r *http.Request) {
	okResp(w, a.store.Teams())
}

func (a *App) handleAddTeam(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Name   string `json:"name"`
		Leader string `json:"leader"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	name := strings.TrimSpace(req.Name)
	if name == "" || len([]rune(name)) > 40 {
		errResp(w, http.StatusBadRequest, 2002, "团队名称不能为空且不超过 40 字")
		return
	}
	err := a.store.Write(func(db *DB) error {
		if teamExists(db, name) {
			return errors.New("团队已存在")
		}
		db.Teams = append(db.Teams, Team{Name: name, Leader: strings.TrimSpace(req.Leader), CreatedAt: now()})
		return nil
	})
	if err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	okResp(w, a.store.Teams())
}

func (a *App) handleTeamsFull(w http.ResponseWriter, r *http.Request) {
	okResp(w, a.store.TeamsFull())
}

// handleUpdateTeam 修改团队名/主持，并同步到该团队下所有账号（表格立即变化）。
func (a *App) handleUpdateTeam(w http.ResponseWriter, r *http.Request) {
	oldName := r.PathValue("name")
	var req struct {
		Name   string `json:"name"`
		Leader string `json:"leader"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	newName := strings.TrimSpace(req.Name)
	leader := strings.TrimSpace(req.Leader)
	if newName == "" || len([]rune(newName)) > 40 {
		errResp(w, http.StatusBadRequest, 2002, "团队名称不能为空且不超过 40 字")
		return
	}
	if len([]rune(leader)) > 40 {
		errResp(w, http.StatusBadRequest, 2002, "主持名不能超过 40 字")
		return
	}
	u := currentUser(r)
	affected := 0
	err := a.store.Write(func(db *DB) error {
		idx := -1
		for i := range db.Teams {
			if db.Teams[i].Name == oldName {
				idx = i
				break
			}
		}
		if idx < 0 {
			return errors.New("团队不存在")
		}
		if newName != oldName && teamExists(db, newName) {
			return errors.New("团队名称已存在")
		}
		db.Teams[idx].Name = newName
		db.Teams[idx].Leader = leader
		for i := range db.Accounts {
			if db.Accounts[i].Team != oldName {
				continue
			}
			db.Accounts[i].Team = newName
			if leader != "" {
				db.Accounts[i].Host = leader
			}
			db.Accounts[i].UpdatedAt = now()
			db.Accounts[i].UpdatedBy = u.Username
			affected++
		}
		appendLog(db, "update", u.Username, "", "",
			fmt.Sprintf("修改团队：%s → %s，主持 %s，同步 %d 个账号", oldName, newName, fallback(leader, "—"), affected))
		return nil
	})
	if err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	okResp(w, map[string]any{"teams": a.store.TeamsFull(), "affected": affected})
}

func (a *App) handleDeleteTeam(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	err := a.store.Write(func(db *DB) error {
		out := make([]Team, 0, len(db.Teams))
		found := false
		for _, t := range db.Teams {
			if t.Name == name {
				found = true
				continue
			}
			out = append(out, t)
		}
		if !found {
			return errors.New("团队不存在")
		}
		db.Teams = out
		return nil
	})
	if err != nil {
		errResp(w, http.StatusNotFound, 2003, err.Error())
		return
	}
	okResp(w, a.store.Teams())
}

// ---------- 用户 ----------

func (a *App) handleListUsers(w http.ResponseWriter, r *http.Request) {
	list := make([]map[string]any, 0, 8)
	a.store.Read(func(db *DB) {
		for _, u := range db.Users {
			list = append(list, publicUser(u))
		}
	})
	okResp(w, list)
}

func (a *App) handleCreateUser(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Username string `json:"username"`
		Name     string `json:"name"`
		Password string `json:"password"`
		Role     string `json:"role"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	req.Username = strings.TrimSpace(req.Username)
	req.Name = strings.TrimSpace(req.Name)
	if !validUsername(req.Username) {
		errResp(w, http.StatusBadRequest, 2002, "用户名需 2-32 位，只能包含字母、数字、下划线、短横线")
		return
	}
	if !validPassword(req.Password) {
		errResp(w, http.StatusBadRequest, 2002, "密码需 8-64 位，且同时包含字母和数字")
		return
	}
	role := req.Role
	if role != "admin" {
		role = "operator"
	}
	if req.Name == "" {
		req.Name = req.Username
	}
	var created User
	err := a.store.Write(func(db *DB) error {
		for _, u := range db.Users {
			if strings.EqualFold(u.Username, req.Username) {
				return errors.New("用户名已存在")
			}
		}
		created = User{
			ID: newID(db, "u"), Username: req.Username, Name: req.Name, Role: role,
			Salt: randomHex(16), CreatedAt: now(),
		}
		created.Hash = hashPassword(req.Password, created.Salt)
		db.Users = append(db.Users, created)
		return nil
	})
	if err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	okResp(w, publicUser(created))
}

func (a *App) handleUpdateUser(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	var req struct {
		Name     string `json:"name"`
		Password string `json:"password"`
		Role     string `json:"role"`
		Disabled *bool  `json:"disabled"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	me := currentUser(r)
	var out User
	err := a.store.Write(func(db *DB) error {
		idx := -1
		for i := range db.Users {
			if db.Users[i].ID == id {
				idx = i
				break
			}
		}
		if idx < 0 {
			return errors.New("用户不存在")
		}
		u := db.Users[idx]
		if n := strings.TrimSpace(req.Name); n != "" {
			u.Name = n
		}
		if req.Role == "admin" || req.Role == "operator" {
			if u.ID == me.ID && req.Role != "admin" && adminCount(db) <= 1 {
				return errors.New("至少保留一个管理员")
			}
			u.Role = req.Role
		}
		if req.Disabled != nil {
			if u.ID == me.ID && *req.Disabled {
				return errors.New("不能停用当前登录账号")
			}
			if *req.Disabled && u.Role == "admin" && adminCount(db) <= 1 {
				return errors.New("至少保留一个管理员")
			}
			u.Disabled = *req.Disabled
		}
		if req.Password != "" {
			if !validPassword(req.Password) {
				return errors.New("密码需 8-64 位，且同时包含字母和数字")
			}
			u.Salt = randomHex(16)
			u.Hash = hashPassword(req.Password, u.Salt)
			u.TokenVersion++
		}
		db.Users[idx] = u
		out = u
		return nil
	})
	if err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	okResp(w, publicUser(out))
}

func (a *App) handleDeleteUser(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	me := currentUser(r)
	err := a.store.Write(func(db *DB) error {
		if id == me.ID {
			return errors.New("不能删除当前登录账号")
		}
		out := make([]User, 0, len(db.Users))
		found := false
		removedAdmin := false
		for _, u := range db.Users {
			if u.ID == id {
				found = true
				removedAdmin = u.Role == "admin"
				continue
			}
			out = append(out, u)
		}
		if !found {
			return errors.New("用户不存在")
		}
		if removedAdmin && adminCount(db) <= 1 {
			return errors.New("至少保留一个管理员")
		}
		db.Users = out
		return nil
	})
	if err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	okResp(w, nil)
}

// ---------- 健康检查 / 静态资源 ----------

func (a *App) handleHealth(w http.ResponseWriter, r *http.Request) {
	host, _ := os.Hostname()
	okResp(w, map[string]any{
		"app":           appName,
		"version":       appVersion,
		"name":          host,
		"time":          now(),
		"uptimeSeconds": int(time.Since(a.started).Seconds()),
		"goVersion":     runtime.Version(),
		"port":          a.cfg.Port,
	})
}

func (a *App) handleStatic(w http.ResponseWriter, r *http.Request) {
	if strings.HasPrefix(r.URL.Path, "/api/") {
		errResp(w, http.StatusNotFound, 2003, "接口不存在")
		return
	}
	serveWeb(w, r, a.cfg.Title)
}

// ---------- 工具 ----------

func appendLog(db *DB, typ, operator, accountID, label, detail string) {
	db.Logs = append(db.Logs, LogEntry{
		ID: newID(db, "L"), Type: typ, Operator: operator, AccountID: accountID,
		AccountLabel: label, Detail: detail, CreatedAt: now(),
	})
}

func newID(db *DB, prefix string) string {
	db.Seq++
	return fmt.Sprintf("%s%05d", prefix, db.Seq)
}

func teamExists(db *DB, name string) bool {
	for _, t := range db.Teams {
		if t.Name == name {
			return true
		}
	}
	return false
}

func adminCount(db *DB) int {
	n := 0
	for _, u := range db.Users {
		if u.Role == "admin" && !u.Disabled {
			n++
		}
	}
	return n
}

func diffFields(a, b Account) []string {
	var changed []string
	pairs := []struct {
		label string
		x, y  *string
	}{
		{"手机卡号", &a.CardNo, &b.CardNo},
		{"号卡实名人", &a.OwnerName, &b.OwnerName},
		{"来源", &a.Source, &b.Source},
		{"位置", &a.Location, &b.Location},
		{"抖音实名", &a.RealName, &b.RealName},
		{"抖音名", &a.DouyinName, &b.DouyinName},
		{"UID", &a.UID, &b.UID},
		{"抖音号", &a.DouyinID, &b.DouyinID},
		{"公会", &a.Guild, &b.Guild},
		{"账号状态", &a.Status, &b.Status},
		{"注销倒计时", &a.DeregisterDeadline, &b.DeregisterDeadline},
		{"所属团队", &a.Team, &b.Team},
		{"账号主持", &a.Host, &b.Host},
		{"备注", &a.Remark, &b.Remark},
	}
	for _, p := range pairs {
		if *p.x != *p.y {
			changed = append(changed, p.label)
		}
	}
	if a.RealNameNeedChange != b.RealNameNeedChange {
		changed = append(changed, "实名标记")
	}
	return changed
}

func fallback(s, def string) string {
	if strings.TrimSpace(s) == "" {
		return def
	}
	return s
}

func atoiDefault(s string, def int) int {
	if s == "" {
		return def
	}
	n, err := strconv.Atoi(s)
	if err != nil {
		return def
	}
	return n
}

func clampedPageSize(n int) int {
	if n <= 0 {
		return 50
	}
	if n > 500 {
		return 500
	}
	return n
}

func maxInt(a, b int) int {
	if a > b {
		return a
	}
	return b
}

func stack() string {
	buf := make([]byte, 8192)
	n := runtime.Stack(buf, false)
	return string(buf[:n])
}
