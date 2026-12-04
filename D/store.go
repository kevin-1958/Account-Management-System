package main

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// Store 负责全部数据的读写与落盘。数据量级别为「几百到几万条」，单 JSON 文件足够，
// 写入采用 临时文件 + rename 的原子替换，并每小时保留一份备份。
type Store struct {
	mu         sync.RWMutex
	dir        string
	path       string
	db         *DB
	lastBackup time.Time
	dirty      bool
	encrypt    bool
	key        []byte
}

// 数据文件加密格式：magic + nonce(12) + AES-256-GCM 密文。
var dbMagic = []byte("TBDATA1\n")

func (s *Store) Dir() string { return s.dir }

func (s *Store) keyPath() string { return filepath.Join(s.dir, "db.key") }

func (s *Store) loadKey(create bool) error {
	b, err := os.ReadFile(s.keyPath())
	if err == nil && len(b) >= 32 {
		s.key = append([]byte(nil), b[:32]...)
		return nil
	}
	if !create {
		return errors.New("数据文件已加密，但缺少 db.key，无法解密；请从备份恢复密钥")
	}
	key := make([]byte, 32)
	if _, err := rand.Read(key); err != nil {
		return err
	}
	if err := os.WriteFile(s.keyPath(), key, 0o600); err != nil {
		return fmt.Errorf("写入数据密钥失败：%w", err)
	}
	s.key = key
	return nil
}

func (s *Store) encryptBytes(plain []byte) ([]byte, error) {
	if len(s.key) == 0 {
		if err := s.loadKey(true); err != nil {
			return nil, err
		}
	}
	block, err := aes.NewCipher(s.key)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	nonce := make([]byte, gcm.NonceSize())
	if _, err := rand.Read(nonce); err != nil {
		return nil, err
	}
	out := make([]byte, 0, len(dbMagic)+len(nonce)+len(plain)+gcm.Overhead())
	out = append(out, dbMagic...)
	out = append(out, nonce...)
	out = gcm.Seal(out, nonce, plain, nil)
	return out, nil
}

func (s *Store) decryptBytes(b []byte) ([]byte, error) {
	if !bytes.HasPrefix(b, dbMagic) {
		return b, nil
	}
	if len(s.key) == 0 {
		if err := s.loadKey(false); err != nil {
			return nil, err
		}
	}
	block, err := aes.NewCipher(s.key)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	body := b[len(dbMagic):]
	if len(body) < gcm.NonceSize() {
		return nil, errors.New("数据文件损坏（密文过短）")
	}
	nonce, ciphertext := body[:gcm.NonceSize()], body[gcm.NonceSize():]
	plain, err := gcm.Open(nil, nonce, ciphertext, nil)
	if err != nil {
		return nil, errors.New("数据文件解密失败（db.key 不匹配或文件损坏）")
	}
	return plain, nil
}

const maxLogs = 20000

func OpenStore(dataDir string, encrypt bool) (*Store, error) {
	if err := os.MkdirAll(filepath.Join(dataDir, "backups"), 0o755); err != nil {
		return nil, err
	}
	s := &Store{
		dir:     dataDir,
		path:    filepath.Join(dataDir, "db.json"),
		encrypt: encrypt,
	}
	if err := s.load(); err != nil {
		return nil, err
	}
	if s.encrypt {
		if err := s.loadKey(true); err != nil {
			return nil, err
		}
		s.encryptLegacyFiles()
	}
	if err := s.persistLocked(true); err != nil {
		return nil, err
	}
	return s, nil
}

// encryptLegacyFiles 把历史明文 .bak / backups 文件也加密，避免开启加密后旧文件仍泄露。
func (s *Store) encryptLegacyFiles() {
	paths := []string{s.path + ".bak"}
	if entries, err := os.ReadDir(filepath.Join(s.dir, "backups")); err == nil {
		for _, e := range entries {
			if !e.IsDir() && strings.HasSuffix(e.Name(), ".json") {
				paths = append(paths, filepath.Join(s.dir, "backups", e.Name()))
			}
		}
	}
	n := 0
	for _, p := range paths {
		b, err := os.ReadFile(p)
		if err != nil || len(b) == 0 || bytes.HasPrefix(b, dbMagic) {
			continue
		}
		enc, err := s.encryptBytes(b)
		if err != nil {
			continue
		}
		if os.WriteFile(p, enc, 0o600) == nil {
			n++
		}
	}
	if n > 0 {
		logf("已把 %d 个历史明文备份/回滚文件迁移为加密格式", n)
	}
}

func (s *Store) load() error {
	candidates := []string{s.path, s.path + ".bak"}
	var lastErr error
	for _, p := range candidates {
		b, err := os.ReadFile(p)
		if err != nil {
			lastErr = err
			continue
		}
		plain, err := s.decryptBytes(b)
		if err != nil {
			return fmt.Errorf("读取 %s 失败：%w", p, err)
		}
		var db DB
		if err := json.Unmarshal(plain, &db); err != nil {
			lastErr = fmt.Errorf("%s 解析失败: %w", p, err)
			continue
		}
		s.db = &db
		lastErr = nil
		break
	}
	if s.db == nil {
		if lastErr != nil && !errors.Is(lastErr, os.ErrNotExist) {
			return fmt.Errorf("数据文件读取失败，已停止启动以免覆盖数据：%w", lastErr)
		}
		s.db = &DB{Version: 1}
		if s.encrypt {
			if err := s.loadKey(true); err != nil {
				return err
			}
		}
	}
	s.seed()
	return nil
}

// seed 补齐必要字段与默认管理员、示例团队。
func (s *Store) seed() {
	db := s.db
	if db.Version == 0 {
		db.Version = 1
	}
	if db.Secret == "" {
		db.Secret = randomHex(32)
	}
	if db.Users == nil {
		db.Users = []User{}
	}
	if db.Teams == nil {
		db.Teams = []Team{}
	}
	if db.Accounts == nil {
		db.Accounts = []Account{}
	}
	if db.Logs == nil {
		db.Logs = []LogEntry{}
	}
	hasAdmin := false
	for _, u := range db.Users {
		if u.Role == "admin" {
			hasAdmin = true
			break
		}
	}
	if !hasAdmin {
		u := User{
			ID:        s.nextID(db, "u"),
			Username:  "admin",
			Name:      "管理员",
			Role:      "admin",
			CreatedAt: now(),
		}
		u.Salt = randomHex(16)
		u.Hash = hashPassword("admin123", u.Salt)
		db.Users = append(db.Users, u)
	}
	if len(db.Teams) == 0 {
		// 不预置团队，保持干净；团队可在「设置」里添加。
	}
}

func (s *Store) nextID(db *DB, prefix string) string {
	db.Seq++
	return fmt.Sprintf("%s%05d", prefix, db.Seq)
}

func (s *Store) persistLocked(force bool) error {
	db := s.db
	if len(db.Logs) > maxLogs {
		db.Logs = db.Logs[len(db.Logs)-maxLogs:]
	}
	b, err := json.MarshalIndent(db, "", "  ")
	if err != nil {
		return err
	}
	if s.encrypt {
		b, err = s.encryptBytes(b)
		if err != nil {
			return err
		}
	}
	tmp := s.path + ".tmp"
	if err := os.WriteFile(tmp, b, 0o644); err != nil {
		return err
	}
	// 每小时备份一次当前库（重命名前把旧文件复制到 backups/）。
	if force || time.Since(s.lastBackup) > time.Hour {
		if old, err := os.ReadFile(s.path); err == nil && len(old) > 0 {
			if s.encrypt && !bytes.HasPrefix(old, dbMagic) {
				if enc, eerr := s.encryptBytes(old); eerr == nil {
					old = enc
				}
			}
			name := filepath.Join(s.dir, "backups", "db-"+time.Now().Format("20060102-150405")+".json")
			mode := os.FileMode(0o644)
			if s.encrypt {
				mode = 0o600
			}
			_ = os.WriteFile(name, old, mode)
			s.lastBackup = time.Now()
			s.pruneBackups()
		} else {
			s.lastBackup = time.Now()
		}
	}
	if err := os.Rename(tmp, s.path); err != nil {
		// Windows 上 rename 覆盖一般可用；失败则退化为直接写。
		if err2 := os.WriteFile(s.path, b, 0o644); err2 != nil {
			return err2
		}
		_ = os.Remove(tmp)
	}
	// 滚动备份：最近一次的成功数据另存为 .bak，供损坏时回滚。
	// 开启加密时即使 force 也要覆盖，避免旧的明文 .bak 残留。
	if !force || s.encrypt {
		_ = os.WriteFile(s.path+".bak", b, 0o600)
	}
	s.dirty = false
	return nil
}

func (s *Store) pruneBackups() {
	entries, err := os.ReadDir(filepath.Join(s.dir, "backups"))
	if err != nil {
		return
	}
	var files []string
	for _, e := range entries {
		if !e.IsDir() && strings.HasPrefix(e.Name(), "db-") {
			files = append(files, e.Name())
		}
	}
	sort.Strings(files)
	for len(files) > 40 {
		_ = os.Remove(filepath.Join(s.dir, "backups", files[0]))
		files = files[1:]
	}
}

// Read 在读锁内执行 fn，fn 返回前不要持有 DB 内部引用。
func (s *Store) Read(fn func(db *DB)) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	fn(s.db)
}

// Write 在写锁内执行 fn，成功后落盘。
func (s *Store) Write(fn func(db *DB) error) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := fn(s.db); err != nil {
		return err
	}
	return s.persistLocked(false)
}

// ---------- 用户 ----------

func (s *Store) FindUser(username string) (User, bool) {
	var out User
	found := false
	s.Read(func(db *DB) {
		for _, u := range db.Users {
			if strings.EqualFold(u.Username, username) {
				out, found = u, true
				return
			}
		}
	})
	return out, found
}

func (s *Store) UserByID(id string) (User, bool) {
	var out User
	found := false
	s.Read(func(db *DB) {
		for _, u := range db.Users {
			if u.ID == id {
				out, found = u, true
				return
			}
		}
	})
	return out, found
}

// cleanOwnerName 去掉「名下 / 【名下】」后缀，库里统一存纯姓名。
func cleanOwnerName(s string) string {
	s = strings.TrimSpace(s)
	for {
		switch {
		case strings.HasSuffix(s, "【名下】"):
			s = strings.TrimSpace(strings.TrimSuffix(s, "【名下】"))
		case strings.HasSuffix(s, "名下"):
			s = strings.TrimSpace(strings.TrimSuffix(s, "名下"))
		default:
			return s
		}
	}
}

// ownerDisplay 展示/导出时统一在号卡实名人后带【名下】。
func ownerDisplay(s string) string {
	s = cleanOwnerName(s)
	if s == "" {
		return ""
	}
	return s + "【名下】"
}

// NormalizeOwnerNames 一次性把历史数据里的「名下」后缀去掉（启动时执行）。
func (s *Store) NormalizeOwnerNames() int {
	changed := 0
	_ = s.Write(func(db *DB) error {
		for i := range db.Accounts {
			cleaned := cleanOwnerName(db.Accounts[i].OwnerName)
			if cleaned != db.Accounts[i].OwnerName {
				db.Accounts[i].OwnerName = cleaned
				changed++
			}
		}
		if changed > 0 {
			appendLog(db, "update", "系统", "", "",
				fmt.Sprintf("系统：修正 %d 个号卡实名人（去掉「名下」后缀，展示时统一带【名下】）", changed))
		}
		return nil
	})
	return changed
}

// ---------- 注销 / 新增账号记录 ----------

func recordsOf(db *DB, kind string) *[]AcctRecord {
	if kind == "reg" {
		return &db.RegisterRecords
	}
	return &db.DeregisterRecords
}

func appendDeregRecord(db *DB, acc Account, date time.Time, by string) {
	acc.DeregisterHours = 0
	acc.DeregisterDeadline = ""
	acc.Status = "deleted"
	db.DeregisterRecords = append(db.DeregisterRecords, AcctRecord{
		ID: newID(db, "D"), Date: date.Format("2006-01-02"), Account: acc,
		CreatedAt: now(), CreatedBy: by,
	})
}

// deregRecordForCycle 该账号这一轮注销是否已有记录（避免补录后到期又重复记一条）。
func deregRecordForCycle(db *DB, accountID string, start time.Time) bool {
	ds := start.Format("2006-01-02")
	for _, r := range db.DeregisterRecords {
		if r.Account.ID == accountID && r.Date == ds {
			return true
		}
	}
	return false
}

func appendRegisterRecord(db *DB, acc Account, date time.Time, by string) {
	db.RegisterRecords = append(db.RegisterRecords, AcctRecord{
		ID: newID(db, "R"), Date: date.Format("2006-01-02"), Account: acc,
		CreatedAt: now(), CreatedBy: by,
	})
}

// BackfillAccountRecords 按现有账号补录一次历史记录：
//   - 当前「已注销」的账号 → 注销记录（日期取注销开始日）
//   - 当前「新号 / 正在使用」的账号 → 新增记录（日期取创建日）
// 只执行一次（RecordsBackfilled 标记）。
func (s *Store) BackfillAccountRecords() (int, int) {
	dereg, reg := 0, 0
	_ = s.Write(func(db *DB) error {
		if db.RecordsBackfilled {
			return errNoChange
		}
		for i := range db.Accounts {
			a := db.Accounts[i]
			switch a.Status {
			case "deleted":
				date := time.Now()
				if t, err := time.Parse(time.RFC3339, a.DeregisterDeadline); err == nil && a.DeregisterHours > 0 {
					date = t.Add(-time.Duration(a.DeregisterHours) * time.Hour)
				} else if t, err := time.Parse(time.RFC3339, a.CreatedAt); err == nil {
					date = t
				}
				appendDeregRecord(db, a, date, "system")
				dereg++
			case "new", "using":
				date := time.Now()
				if t, err := time.Parse(time.RFC3339, a.CreatedAt); err == nil {
					date = t
				}
				appendRegisterRecord(db, a, date, "system")
				reg++
			}
		}
		db.RecordsBackfilled = true
		appendLog(db, "update", "系统", "", "",
			fmt.Sprintf("系统：补录历史记录（注销 %d 条 / 新增 %d 条）", dereg, reg))
		return nil
	})
	return dereg, reg
}

// QueryRecords 返回某类记录（dereg/reg），按日期倒序，支持关键字过滤。
func (s *Store) QueryRecords(kind, keyword string) []AcctRecord {
	var out []AcctRecord
	s.Read(func(db *DB) {
		src := *recordsOf(db, kind)
		for i := len(src) - 1; i >= 0; i-- {
			r := src[i]
			if keyword != "" && !recordMatch(r.Account, keyword) {
				continue
			}
			out = append(out, r)
		}
	})
	return out
}

func recordMatch(a Account, kw string) bool {
	fields := []string{a.CardNo, a.OwnerName, a.RealName, a.DouyinName, a.UID, a.DouyinID, a.Guild, a.Team, a.Host}
	for _, f := range fields {
		if containsFold(f, kw) {
			return true
		}
	}
	return false
}

// ---------- 账号查询 ----------

type AccountQuery struct {
	Keyword    string
	CardNo     string
	OwnerName  string
	RealName   string
	DouyinName string
	Team       string   // __none__ 表示未分团
	Status     string   // 单个状态
	StatusIn   []string // 多个状态（任选其一）
	Page       int
	PageSize   int
	Sort       string
}

func matchAccount(a *Account, q AccountQuery) bool {
	if q.CardNo != "" && !containsFold(a.CardNo, q.CardNo) {
		return false
	}
	if q.OwnerName != "" && !containsFold(a.OwnerName, q.OwnerName) {
		return false
	}
	if q.RealName != "" && !containsFold(a.RealName, q.RealName) {
		return false
	}
	if q.DouyinName != "" && !containsFold(a.DouyinName, q.DouyinName) {
		return false
	}
	if q.Team != "" {
		if q.Team == "__none__" {
			if a.Team != "" {
				return false
			}
		} else if a.Team != q.Team {
			return false
		}
	}
	if q.Status != "" && a.Status != q.Status {
		return false
	}
	if len(q.StatusIn) > 0 {
		hit := false
		for _, st := range q.StatusIn {
			if a.Status == st {
				hit = true
				break
			}
		}
		if !hit {
			return false
		}
	}
	if q.Keyword != "" {
		fields := []string{a.CardNo, a.OwnerName, a.Source, a.Location, a.RealName,
			a.DouyinName, a.UID, a.DouyinID, a.Guild, a.Team, a.Host, a.Remark, a.ID}
		hit := false
		for _, f := range fields {
			if containsFold(f, q.Keyword) {
				hit = true
				break
			}
		}
		if !hit {
			return false
		}
	}
	return true
}

func sortAccounts(list []Account) {
	sort.SliceStable(list, func(i, j int) bool {
		return lessAccount(list[i], list[j])
	})
}

// sortAccountList 按前端指定方式排序；deregister 用于注销列表：快到期的排前面。
func sortAccountList(list []Account, mode string) {
	switch mode {
	case "deregister":
		sort.SliceStable(list, func(i, j int) bool {
			di, dj := list[i].DeregisterDeadline, list[j].DeregisterDeadline
			if (di == "") != (dj == "") {
				return di != ""
			}
			if di != dj {
				return di < dj
			}
			return lessAccount(list[i], list[j])
		})
	default:
		sortAccounts(list)
	}
}

func lessAccount(a, b Account) bool {
	sa, sb := statusOrder[a.Status], statusOrder[b.Status]
	if sa != sb {
		return sa < sb
	}
	ae, be := a.Team == "", b.Team == ""
	if ae != be {
		return ae // 未分团排在本状态最前
	}
	if !ae && a.Team != b.Team {
		return a.Team < b.Team
	}
	if a.OwnerName != b.OwnerName {
		return a.OwnerName < b.OwnerName
	}
	if a.CardNo != b.CardNo {
		return a.CardNo < b.CardNo
	}
	return a.ID < b.ID
}

// QueryAccounts 返回过滤、排序、分页后的账号与总数。
func (s *Store) QueryAccounts(q AccountQuery) ([]Account, int) {
	// 搜索时允许用户输入「张三【名下】」或「张三名下」，统一按纯姓名匹配
	q.OwnerName = cleanOwnerName(q.OwnerName)
	q.Keyword = cleanOwnerName(q.Keyword)
	out := make([]Account, 0, 64)
	s.Read(func(db *DB) {
		for i := range db.Accounts {
			if matchAccount(&db.Accounts[i], q) {
				out = append(out, db.Accounts[i])
			}
		}
	})
	if q.Sort == "created" {
		sort.SliceStable(out, func(i, j int) bool {
			if out[i].CreatedAt != out[j].CreatedAt {
				return out[i].CreatedAt > out[j].CreatedAt
			}
			return out[i].ID > out[j].ID
		})
	} else {
		sortAccountList(out, q.Sort)
	}
	total := len(out)
	if q.Page < 1 {
		q.Page = 1
	}
	if q.PageSize <= 0 {
		q.PageSize = 50
	}
	start := (q.Page - 1) * q.PageSize
	if start >= total {
		return []Account{}, total
	}
	end := start + q.PageSize
	if end > total {
		end = total
	}
	return out[start:end], total
}

func (s *Store) AllAccounts(q AccountQuery) []Account {
	var out []Account
	s.Read(func(db *DB) {
		for i := range db.Accounts {
			if matchAccount(&db.Accounts[i], q) {
				out = append(out, db.Accounts[i])
			}
		}
	})
	if q.Sort == "created" {
		sort.SliceStable(out, func(i, j int) bool { return out[i].CreatedAt > out[j].CreatedAt })
	} else {
		sortAccountList(out, q.Sort)
	}
	return out
}

func (s *Store) GetAccount(id string) (Account, bool) {
	var out Account
	found := false
	s.Read(func(db *DB) {
		for _, a := range db.Accounts {
			if a.ID == id {
				out, found = a, true
				return
			}
		}
	})
	return out, found
}

// ---------- 日志查询 ----------

type LogQuery struct {
	Type     string
	Keyword  string
	Page     int
	PageSize int
}

func matchLog(l *LogEntry, q LogQuery) bool {
	if q.Type != "" && q.Type != "all" && l.Type != q.Type {
		return false
	}
	if q.Keyword != "" {
		fields := []string{l.Detail, l.Operator, l.AccountLabel, l.AccountID}
		hit := false
		for _, f := range fields {
			if containsFold(f, q.Keyword) {
				hit = true
				break
			}
		}
		if !hit {
			return false
		}
	}
	return true
}

func (s *Store) QueryLogs(q LogQuery) ([]LogEntry, int) {
	out := make([]LogEntry, 0, 64)
	s.Read(func(db *DB) {
		for i := len(db.Logs) - 1; i >= 0; i-- {
			if matchLog(&db.Logs[i], q) {
				out = append(out, db.Logs[i])
			}
		}
	})
	total := len(out)
	if q.Page < 1 {
		q.Page = 1
	}
	if q.PageSize <= 0 {
		q.PageSize = 50
	}
	start := (q.Page - 1) * q.PageSize
	if start >= total {
		return []LogEntry{}, total
	}
	end := start + q.PageSize
	if end > total {
		end = total
	}
	return out[start:end], total
}

func (s *Store) AllLogs(q LogQuery) []LogEntry {
	var out []LogEntry
	s.Read(func(db *DB) {
		for i := len(db.Logs) - 1; i >= 0; i-- {
			if matchLog(&db.Logs[i], q) {
				out = append(out, db.Logs[i])
			}
		}
	})
	return out
}

// ---------- 团队 / 主持 ----------

func (s *Store) Teams() []string {
	var names []string
	s.Read(func(db *DB) {
		names = make([]string, 0, len(db.Teams))
		for _, t := range db.Teams {
			names = append(names, t.Name)
		}
	})
	sort.Strings(names)
	return names
}

func (s *Store) Hosts() []string {
	seen := map[string]bool{}
	var out []string
	s.Read(func(db *DB) {
		for _, a := range db.Accounts {
			if a.Host != "" && !seen[a.Host] {
				seen[a.Host] = true
				out = append(out, a.Host)
			}
		}
		for _, t := range db.Teams {
			if t.Leader != "" && !seen[t.Leader] {
				seen[t.Leader] = true
				out = append(out, t.Leader)
			}
		}
	})
	sort.Strings(out)
	return out
}

// TeamsFull 返回团队完整信息（含主持），按名称排序。
func (s *Store) TeamsFull() []Team {
	var out []Team
	s.Read(func(db *DB) {
		out = append(out, db.Teams...)
	})
	sort.Slice(out, func(i, j int) bool { return out[i].Name < out[j].Name })
	return out
}

// BackfillTeamLeaders 给历史团队补主持：取该团队账号里出现最多的主持。
func (s *Store) BackfillTeamLeaders() int {
	changed := 0
	_ = s.Write(func(db *DB) error {
		byTeam := map[string]map[string]int{}
		for _, a := range db.Accounts {
			if a.Team == "" || a.Host == "" {
				continue
			}
			if byTeam[a.Team] == nil {
				byTeam[a.Team] = map[string]int{}
			}
			byTeam[a.Team][a.Host]++
		}
		for i := range db.Teams {
			if db.Teams[i].Leader != "" {
				continue
			}
			best, bestN := "", 0
			for host, n := range byTeam[db.Teams[i].Name] {
				if n > bestN || (n == bestN && host < best) {
					best, bestN = host, n
				}
			}
			if best != "" {
				db.Teams[i].Leader = best
				changed++
			}
		}
		if changed > 0 {
			appendLog(db, "update", "系统", "", "",
				fmt.Sprintf("系统：为 %d 个团队补齐主持（按现有账号推断）", changed))
		}
		return nil
	})
	return changed
}

func (s *Store) Sources() []string {
	seen := map[string]bool{}
	var out []string
	s.Read(func(db *DB) {
		for _, a := range db.Accounts {
			if a.Source != "" && !seen[a.Source] {
				seen[a.Source] = true
				out = append(out, a.Source)
			}
		}
	})
	sort.Strings(out)
	return out
}

func (s *Store) Stats() map[string]int {
	res := map[string]int{"total": 0, "teams": 0, "hosts": 0}
	s.Read(func(db *DB) {
		res["total"] = len(db.Accounts)
		res["teams"] = len(db.Teams)
		res["hosts"] = len(HostsFrom(db))
		for _, a := range db.Accounts {
			res[a.Status]++
		}
	})
	return res
}

func HostsFrom(db *DB) []string {
	seen := map[string]bool{}
	var out []string
	for _, a := range db.Accounts {
		if a.Host != "" && !seen[a.Host] {
			seen[a.Host] = true
			out = append(out, a.Host)
		}
	}
	return out
}

// ---------- 注销倒计时 ----------

var errNoChange = errors.New("no change")

// SweepDeregister 扫描注销账号：
//   - 只有「已注销」才有 168 小时剩余注销倒计时，缺的补上
//   - 「待注销」不参与倒计时，历史遗留的倒计时字段会被清掉
//   - 已注销倒计时到期的自动把状态改为「待注册」，并写一条操作记录
func (s *Store) SweepDeregister() int {
	nowT := time.Now()
	changed, seeded := 0, 0
	_ = s.Write(func(db *DB) error {
		changed, seeded = 0, 0
		for i := range db.Accounts {
			a := &db.Accounts[i]
			if a.Status == "wait_del" {
				// 待注销只是待办，不应该有剩余时间
				if a.DeregisterHours != 0 || a.DeregisterDeadline != "" {
					a.DeregisterHours = 0
					a.DeregisterDeadline = ""
					a.UpdatedAt = nowT.Format(time.RFC3339)
					a.UpdatedBy = "system"
					seeded++
				}
				continue
			}
			if a.Status != "deleted" {
				continue
			}
			if a.DeregisterDeadline == "" {
				// 历史数据（或手工改库）没有倒计时：按默认 168 小时补上
				a.DeregisterHours = 168
				a.DeregisterDeadline = nowT.Add(168 * time.Hour).Format(time.RFC3339)
				a.UpdatedAt = nowT.Format(time.RFC3339)
				a.UpdatedBy = "system"
				seeded++
				continue
			}
			d, err := time.Parse(time.RFC3339, a.DeregisterDeadline)
			if err != nil {
				a.DeregisterHours = 168
				a.DeregisterDeadline = nowT.Add(168 * time.Hour).Format(time.RFC3339)
				seeded++
				continue
			}
			if nowT.Before(d) {
				continue
			}
			label := a.Label()
			snapshot := *a
			start := d
			if a.DeregisterHours > 0 {
				start = d.Add(-time.Duration(a.DeregisterHours) * time.Hour)
			}
			if !deregRecordForCycle(db, a.ID, start) {
				appendDeregRecord(db, snapshot, d, "system")
			}
			a.Status = "wait_reg"
			a.DeregisterHours = 0
			a.DeregisterDeadline = ""
			a.UpdatedAt = nowT.Format(time.RFC3339)
			a.UpdatedBy = "system"
			appendLog(db, "update", "system", a.ID, label,
				"已注销满 168 小时，状态自动转为待注册："+label)
			changed++
		}
		if seeded > 0 {
			appendLog(db, "update", "system", "", "",
				fmt.Sprintf("系统：修正 %d 个账号的注销倒计时（仅已注销保留，待注销清除）", seeded))
		}
		if changed == 0 && seeded == 0 {
			return errNoChange
		}
		return nil
	})
	if changed > 0 {
		logf("注销倒计时到期：%d 个账号已自动转为待注册", changed)
	}
	if seeded > 0 {
		logf("注销倒计时修正：%d 个账号", seeded)
	}
	return changed + seeded
}

// ---------- 备份 / 恢复 ----------

type BackupInfo struct {
	Name string `json:"name"`
	Size int64  `json:"size"`
	Time string `json:"time"`
}

func (s *Store) BackupDir() string {
	return filepath.Join(s.dir, "backups")
}

// snapshotLocked 把当前内存数据写成一份备份文件（调用方需持写锁）。
func (s *Store) snapshotLocked(tag string) (string, error) {
	b, err := json.MarshalIndent(s.db, "", "  ")
	if err != nil {
		return "", err
	}
	if s.encrypt {
		b, err = s.encryptBytes(b)
		if err != nil {
			return "", err
		}
	}
	stamp := time.Now().Format("20060102-150405")
	name := "db-" + stamp + ".json"
	if tag != "" {
		name = "db-" + stamp + "-" + tag + ".json"
	}
	p := filepath.Join(s.BackupDir(), name)
	if err := os.WriteFile(p, b, 0o644); err != nil {
		return "", err
	}
	s.pruneBackups()
	return name, nil
}

// CreateSnapshot 手动备份，返回文件名。
func (s *Store) CreateSnapshot(tag string) (string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.snapshotLocked(tag)
}

// DBJSON 导出当前数据（用于下载）。
func (s *Store) DBJSON() ([]byte, error) {
	var b []byte
	var err error
	s.Read(func(db *DB) {
		b, err = json.MarshalIndent(db, "", "  ")
	})
	return b, err
}

func (s *Store) ListBackups() []BackupInfo {
	entries, err := os.ReadDir(s.BackupDir())
	if err != nil {
		return []BackupInfo{}
	}
	list := make([]BackupInfo, 0, len(entries))
	for _, e := range entries {
		if e.IsDir() || !validBackupName(e.Name()) {
			continue
		}
		info, err := e.Info()
		if err != nil {
			continue
		}
		list = append(list, BackupInfo{Name: e.Name(), Size: info.Size(), Time: info.ModTime().Format(time.RFC3339)})
	}
	sort.Slice(list, func(i, j int) bool { return list[i].Time > list[j].Time })
	return list
}

func (s *Store) BackupPath(name string) (string, bool) {
	if !validBackupName(name) {
		return "", false
	}
	p := filepath.Join(s.BackupDir(), name)
	st, err := os.Stat(p)
	if err != nil || st.IsDir() {
		return "", false
	}
	return p, true
}

func (s *Store) DeleteBackup(name string) error {
	p, ok := s.BackupPath(name)
	if !ok {
		return errors.New("备份文件不存在")
	}
	return os.Remove(p)
}

// Restore 用上传/选中的备份覆盖当前数据；覆盖前会先给当前库留快照。
func (s *Store) Restore(data []byte) error {
	plain, err := s.decryptBytes(data)
	if err != nil {
		return err
	}
	data = plain
	var db DB
	if err := json.Unmarshal(data, &db); err != nil {
		return fmt.Errorf("文件不是有效的备份（JSON 解析失败）：%v", err)
	}
	if len(db.Users) == 0 {
		return errors.New("备份文件缺少用户数据，已拒绝恢复")
	}
	if db.Version == 0 {
		db.Version = 1
	}
	if db.Secret == "" {
		db.Secret = randomHex(32)
	}
	if db.Accounts == nil {
		db.Accounts = []Account{}
	}
	if db.Logs == nil {
		db.Logs = []LogEntry{}
	}
	if db.Teams == nil {
		db.Teams = []Team{}
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	if _, err := s.snapshotLocked("before-restore"); err != nil {
		return fmt.Errorf("恢复前备份失败：%v", err)
	}
	s.db = &db
	s.seed()
	if err := s.persistLocked(true); err != nil {
		return err
	}
	s.lastBackup = time.Now()
	return nil
}

func (s *Store) RestoreFile(path string) error {
	b, err := os.ReadFile(path)
	if err != nil {
		return fmt.Errorf("读取备份文件失败：%v", err)
	}
	return s.Restore(b)
}

func validBackupName(name string) bool {
	if len(name) > 90 || !strings.HasPrefix(name, "db-") || !strings.HasSuffix(name, ".json") {
		return false
	}
	for _, r := range name {
		ok := r == '-' || r == '.' || r == '_' ||
			(r >= '0' && r <= '9') || (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z')
		if !ok {
			return false
		}
	}
	return true
}

// ---------- 工具 ----------

func containsFold(s, sub string) bool {
	if sub == "" {
		return true
	}
	return strings.Contains(strings.ToLower(s), strings.ToLower(sub))
}

func randomHex(n int) string {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		return fmt.Sprintf("%d", time.Now().UnixNano())
	}
	return hex.EncodeToString(b)
}

func now() string {
	return time.Now().Format(time.RFC3339)
}
