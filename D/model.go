package main

// StatusDef 账号状态定义，前端与导出共用，顺序即默认排序顺序。
type StatusDef struct {
	Key   string `json:"key"`
	Label string `json:"label"`
	Color string `json:"color"`
}

var StatusList = []StatusDef{
	{Key: "using", Label: "正在使用", Color: "#22c55e"},
	{Key: "new", Label: "新号", Color: "#3b82f6"},
	{Key: "wait_reg", Label: "待注册", Color: "#94a3b8"},
	{Key: "wait_real", Label: "待实名", Color: "#14b8a6"},
	{Key: "wait_del", Label: "待注销", Color: "#f59e0b"},
	{Key: "deleted", Label: "已注销", Color: "#64748b"},
	{Key: "banned", Label: "封号", Color: "#ef4444"},
	{Key: "other", Label: "其他", Color: "#a78bfa"},
}

var statusOrder = func() map[string]int {
	m := make(map[string]int, len(StatusList))
	for i, s := range StatusList {
		m[s.Key] = i
	}
	return m
}()

var statusLabel = func() map[string]string {
	m := make(map[string]string, len(StatusList))
	for _, s := range StatusList {
		m[s.Key] = s.Label
	}
	return m
}()

// normalizeStatus 非法或空状态归为 other。
func normalizeStatus(s string) string {
	if _, ok := statusOrder[s]; ok {
		return s
	}
	return "other"
}

// Account 一个团播账号（手机卡 + 抖音账号）的完整档案。
type Account struct {
	ID         string `json:"id"`
	CardNo     string `json:"cardNo"`     // 手机卡号
	OwnerName  string `json:"ownerName"`  // 机主姓名
	Source     string `json:"source"`     // 来源
	Location   string `json:"location"`   // 位置
	RealName   string `json:"realName"`   // 抖音实名
	// 抖音实名标记：true 表示「需更换实名」（在实名下方显示小字标记）
	RealNameNeedChange bool   `json:"realNameNeedChange"`
	DouyinName         string `json:"douyinName"` // 抖音名
	UID        string `json:"uid"`        // UID
	DouyinID   string `json:"douyinId"`   // 抖音号
	Guild      string `json:"guild"`      // 公会
	Status     string `json:"status"`     // 账号状态 key
	Team       string `json:"team"`       // 所属团队，空串=未分团
	Host       string `json:"host"`       // 账号主持
	Remark     string `json:"remark"`     // 备注

	// 注销倒计时：状态为待注销/已注销时生效，到期自动转为待注册
	DeregisterHours    int    `json:"deregisterHours"`    // 用户设定的小时数（默认 168）
	DeregisterDeadline string `json:"deregisterDeadline"` // 到期时间 RFC3339，空表示无倒计时

	CreatedAt string `json:"createdAt"`
	UpdatedAt string `json:"updatedAt"`
	CreatedBy string `json:"createdBy"`
	UpdatedBy string `json:"updatedBy"`
}

// Label 用于日志中的账号标识：卡号 / 机主 / 抖音名。
func (a Account) Label() string {
	s := a.CardNo
	if s == "" {
		s = a.DouyinName
	}
	if s == "" {
		s = a.ID
	}
	if a.OwnerName != "" && a.OwnerName != s {
		s += " / " + a.OwnerName
	}
	return s
}

// LogEntry 操作日志；Type=create 即「新增账号记录」。
type LogEntry struct {
	ID           string `json:"id"`
	Type         string `json:"type"` // create|update|delete|handover
	Operator     string `json:"operator"`
	AccountID    string `json:"accountId"`
	AccountLabel string `json:"accountLabel"`
	Detail       string `json:"detail"`
	CreatedAt    string `json:"createdAt"`
}

// User 系统用户，Role=admin 可管理用户与团队。
type User struct {
	ID        string `json:"id"`
	Username  string `json:"username"`
	Name      string `json:"name"`
	Role      string `json:"role"`
	TokenVersion int `json:"tokenVersion"`
	Salt      string `json:"salt"`
	Hash      string `json:"hash"`
	Disabled  bool   `json:"disabled"`
	CreatedAt string `json:"createdAt"`
}

// Team 团队，仅作为下拉选项与筛选维度的字典。
type Team struct {
	Name      string `json:"name"`
	Leader    string `json:"leader"`
	CreatedAt string `json:"createdAt"`
}

// DB 全部持久化数据，存为单个 JSON 文件，写入使用临时文件 + 原子重命名。
// AcctRecord 注销/新增账号的独立记录（快照），Date 为注销日期或新增日期。
type AcctRecord struct {
	ID        string  `json:"id"`
	Date      string  `json:"date"`
	Account   Account `json:"account"`
	CreatedAt string  `json:"createdAt"`
	CreatedBy string  `json:"createdBy"`
}

type DB struct {
	Version  int        `json:"version"`
	Seq      int64      `json:"seq"`
	Secret   string     `json:"secret"`
	Users    []User     `json:"users"`
	Teams    []Team     `json:"teams"`
	Accounts []Account  `json:"accounts"`
	Logs     []LogEntry `json:"logs"`

	DeregisterRecords []AcctRecord `json:"deregisterRecords"` // 账号注销记录
	RegisterRecords   []AcctRecord `json:"registerRecords"`   // 新增账号记录
	RecordsBackfilled bool         `json:"recordsBackfilled"` // 是否已按现有账号补录过历史记录

	Todos []Todo `json:"todos"` // 账号交接待办
}
