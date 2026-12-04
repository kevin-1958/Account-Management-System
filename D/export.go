package main

import (
	"archive/zip"
	"bytes"
	"encoding/csv"
	"fmt"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"
)

const xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

// ---------- 导出入口 ----------

var accountHeaders = []string{"序号", "手机卡号", "号卡实名人", "来源", "位置", "抖音实名", "实名标记", "抖音名",
	"UID", "抖音号", "公会", "账号状态", "注销剩余(小时)", "所属团队", "账号主持", "备注", "创建时间", "更新时间", "创建人"}

var logHeaders = []string{"序号", "时间", "类型", "操作者", "账号", "详情"}

var logTypeLabels = map[string]string{
	"create":   "新增账号",
	"update":   "修改账号",
	"delete":   "删除账号",
	"handover": "账号交接",
	"logout":   "退出登录",
}

// 剩余注销小时数（保留一位小数）；无倒计时返回空。
func remainHoursText(deadline string) string {
	if deadline == "" {
		return ""
	}
	t, err := time.Parse(time.RFC3339, deadline)
	if err != nil {
		return ""
	}
	h := time.Until(t).Hours()
	if h < 0 {
		h = 0
	}
	return strconv.FormatFloat(h, 'f', 1, 64)
}

func accountRows(rows []Account) [][]string {
	out := make([][]string, 0, len(rows))
	for i, a := range rows {
		flag := ""
		if a.RealNameNeedChange {
			flag = "需更换实名"
		}
		out = append(out, []string{
			strconv.Itoa(i + 1), a.CardNo, ownerDisplay(a.OwnerName), a.Source, a.Location, a.RealName, flag, a.DouyinName,
			a.UID, a.DouyinID, a.Guild, statusLabel[a.Status], remainHoursText(a.DeregisterDeadline),
			a.Team, a.Host, a.Remark,
			formatTime(a.CreatedAt), formatTime(a.UpdatedAt), a.CreatedBy,
		})
	}
	return out
}

var recordHeaders = []string{"序号", "日期", "手机卡号", "号卡实名人", "来源", "位置", "抖音实名", "实名标记",
	"抖音名", "UID", "抖音号", "公会", "账号状态", "所属团队", "账号主持", "创建时间"}

func recordRows(recs []AcctRecord) [][]string {
	out := make([][]string, 0, len(recs))
	for i, rec := range recs {
		a := rec.Account
		flag := ""
		if a.RealNameNeedChange {
			flag = "需更换实名"
		}
		out = append(out, []string{
			strconv.Itoa(i + 1), rec.Date, a.CardNo, ownerDisplay(a.OwnerName), a.Source, a.Location,
			a.RealName, flag, a.DouyinName, a.UID, a.DouyinID, a.Guild,
			statusLabel[a.Status], a.Team, a.Host, formatTime(a.CreatedAt),
		})
	}
	return out
}

func recordsXLSX(recs []AcctRecord) ([]byte, error) {
	return buildXLSX("账号记录", recordHeaders, recordRows(recs), []int{6, 12, 16, 16, 10, 10, 14, 12, 18, 18, 18, 14, 12, 14, 12, 20})
}

func recordsCSV(recs []AcctRecord) []byte {
	return toCSV(recordHeaders, recordRows(recs))
}

func logRows(rows []LogEntry) [][]string {
	out := make([][]string, 0, len(rows))
	for i, l := range rows {
		out = append(out, []string{
			strconv.Itoa(i + 1), formatTime(l.CreatedAt), logTypeLabels[l.Type],
			l.Operator, l.AccountLabel, l.Detail,
		})
	}
	return out
}

func accountsXLSX(rows []Account) ([]byte, error) {
	return buildXLSX("账号列表", accountHeaders, accountRows(rows), []int{6, 16, 16, 12, 12, 16, 14, 18, 18, 18, 14, 12, 14, 14, 12, 24, 20, 20, 12})
}

func logsXLSX(rows []LogEntry) ([]byte, error) {
	return buildXLSX("操作记录", logHeaders, logRows(rows), []int{6, 20, 12, 12, 24, 60})
}

func accountsCSV(rows []Account) []byte {
	return toCSV(accountHeaders, accountRows(rows))
}

func logsCSV(rows []LogEntry) []byte {
	return toCSV(logHeaders, logRows(rows))
}

func formatTime(s string) string {
	if s == "" {
		return ""
	}
	if t, err := time.Parse(time.RFC3339, s); err == nil {
		return t.Format("2006-01-02 15:04:05")
	}
	return s
}

// csvSafe 防止 Excel 把单元格当公式执行（CSV 注入）。
func csvSafe(v string) string {
	if v == "" {
		return v
	}
	switch v[0] {
	case '=', '+', '-', '@', '\t', '\r':
		return "'" + v
	}
	return v
}

func toCSV(headers []string, rows [][]string) []byte {
	var buf bytes.Buffer
	cw := csv.NewWriter(&buf)
	_ = cw.Write(headers)
	for _, r := range rows {
		safe := make([]string, len(r))
		for i, v := range r {
			safe[i] = csvSafe(v)
		}
		_ = cw.Write(safe)
	}
	cw.Flush()
	return buf.Bytes()
}

func withBOM(b []byte) []byte {
	return append([]byte{0xEF, 0xBB, 0xBF}, b...)
}

func writeDownload(w http.ResponseWriter, filename, ctype string, data []byte) {
	h := w.Header()
	h.Set("Content-Type", ctype)
	h.Set("Content-Length", strconv.Itoa(len(data)))
	h.Set("Cache-Control", "no-store")
	ext := ".xlsx"
	if strings.HasSuffix(filename, ".csv") {
		ext = ".csv"
	}
	h.Set("Content-Disposition", fmt.Sprintf(
		`attachment; filename="export%s"; filename*=UTF-8''%s`, ext, url.PathEscape(filename)))
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(data)
}

// ---------- 极简 XLSX 生成器（仅用标准库） ----------

func buildXLSX(sheetName string, headers []string, rows [][]string, widths []int) ([]byte, error) {
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)

	add := func(name, content string) error {
		f, err := zw.Create(name)
		if err != nil {
			return err
		}
		_, err = f.Write([]byte(content))
		return err
	}

	if err := add("[Content_Types].xml", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>`); err != nil {
		return nil, err
	}

	if err := add("_rels/.rels", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>`); err != nil {
		return nil, err
	}

	if err := add("xl/workbook.xml", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
<sheets><sheet name="`+xmlEscape(sheetName)+`" sheetId="1" r:id="rId1"/></sheets>
</workbook>`); err != nil {
		return nil, err
	}

	if err := add("xl/_rels/workbook.xml.rels", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>`); err != nil {
		return nil, err
	}

	if err := add("xl/styles.xml", stylesXML); err != nil {
		return nil, err
	}

	var sb strings.Builder
	sb.WriteString(`<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>
<sheetFormatPr defaultRowHeight="18"/>
`)
	if len(widths) > 0 {
		sb.WriteString("<cols>")
		for i, w := range widths {
			sb.WriteString(fmt.Sprintf(`<col min="%d" max="%d" width="%d" customWidth="1"/>`, i+1, i+1, w))
		}
		sb.WriteString("</cols>")
	}
	sb.WriteString("<sheetData>")
	// 表头
	sb.WriteString(`<row r="1" ht="24" customHeight="1">`)
	for i, h := range headers {
		sb.WriteString(fmt.Sprintf(`<c r="%s1" s="1" t="inlineStr"><is><t>%s</t></is></c>`, colName(i), xmlEscape(h)))
	}
	sb.WriteString("</row>")
	// 数据行
	for ri, row := range rows {
		r := ri + 2
		sb.WriteString(fmt.Sprintf(`<row r="%d">`, r))
		for ci, val := range row {
			cell := colName(ci) + strconv.Itoa(r)
			if val == "" {
				sb.WriteString(fmt.Sprintf(`<c r="%s" s="2"/>`, cell))
				continue
			}
			if isNumeric(val) {
				sb.WriteString(fmt.Sprintf(`<c r="%s" s="2"><v>%s</v></c>`, cell, val))
				continue
			}
			sb.WriteString(fmt.Sprintf(`<c r="%s" s="2" t="inlineStr"><is><t xml:space="preserve">%s</t></is></c>`, cell, xmlEscape(val)))
		}
		sb.WriteString("</row>")
	}
	sb.WriteString("</sheetData></worksheet>")

	if err := add("xl/worksheets/sheet1.xml", sb.String()); err != nil {
		return nil, err
	}
	if err := zw.Close(); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

const stylesXML = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<fonts count="3">
<font><sz val="11"/><name val="微软雅黑"/></font>
<font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="微软雅黑"/></font>
<font><sz val="11"/><name val="微软雅黑"/></font>
</fonts>
<fills count="3">
<fill><patternFill patternType="none"/></fill>
<fill><patternFill patternType="gray125"/></fill>
<fill><patternFill patternType="solid"><fgColor rgb="FF2F5AF3"/><bgColor indexed="64"/></patternFill></fill>
</fills>
<borders count="2">
<border><left/><right/><top/><bottom/><diagonal/></border>
<border><left style="thin"><color rgb="FFD9DEE8"/></left><right style="thin"><color rgb="FFD9DEE8"/></right><top style="thin"><color rgb="FFD9DEE8"/></top><bottom style="thin"><color rgb="FFD9DEE8"/></bottom><diagonal/></border>
</borders>
<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
<cellXfs count="3">
<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
<xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
<xf numFmtId="0" fontId="2" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="center"/></xf>
</cellXfs>
<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
</styleSheet>`

func colName(i int) string {
	name := ""
	for i >= 0 {
		name = string(rune('A'+i%26)) + name
		i = i/26 - 1
	}
	return name
}

func xmlEscape(s string) string {
	r := strings.NewReplacer("&", "&amp;", "<", "&lt;", ">", "&gt;", `"`, "&quot;", "'", "&apos;")
	return r.Replace(s)
}

// isNumeric 仅纯数字（且不以 0 开头）按数值写入，避免卡号被 Excel 转成科学计数。
func isNumeric(s string) bool {
	if s == "" || len(s) > 9 {
		return false
	}
	if len(s) > 1 && s[0] == '0' {
		return false
	}
	for _, c := range s {
		if c < '0' || c > '9' {
			return false
		}
	}
	return true
}
