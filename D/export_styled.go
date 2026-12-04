package main

import (
	"archive/zip"
	"bytes"
	"fmt"
	"strconv"
	"strings"
)

// StyledCell 带字体颜色 / 填充色的单元格。
type StyledCell struct {
	Value     string
	FontColor string // #rrggbb，空表示默认
	Fill      string // #rrggbb，空表示无填充
	Bold      bool
}

type SheetSpec struct {
	Name    string
	Headers []string
	Widths  []int
	Rows    [][]StyledCell
}

type tintSpec struct {
	Color string  `json:"color"`
	Alpha float64 `json:"alpha"`
}

func normHex(h string) string {
	h = strings.TrimSpace(strings.TrimPrefix(h, "#"))
	if len(h) == 3 {
		h = string([]byte{h[0], h[0], h[1], h[1], h[2], h[2]})
	}
	if len(h) != 6 {
		return ""
	}
	return strings.ToUpper(h)
}

func parseRGB(hex string) (int, int, int, bool) {
	h := normHex(hex)
	if h == "" {
		return 0, 0, 0, false
	}
	r, _ := strconv.ParseInt(h[0:2], 16, 32)
	g, _ := strconv.ParseInt(h[2:4], 16, 32)
	b, _ := strconv.ParseInt(h[4:6], 16, 32)
	return int(r), int(g), int(b), true
}

func hexFromRGB(r, g, b int) string {
	clamp := func(v int) int {
		if v < 0 {
			return 0
		}
		if v > 255 {
			return 255
		}
		return v
	}
	return fmt.Sprintf("#%02X%02X%02X", clamp(r), clamp(g), clamp(b))
}

// blendWhite 把颜色按 alpha 混到白底上，用于 Excel 单元格底色。
func blendWhite(hex string, alpha float64) string {
	r, g, b, ok := parseRGB(hex)
	if !ok {
		return ""
	}
	if alpha <= 0 {
		alpha = 0.1
	}
	if alpha > 1 {
		alpha = 1
	}
	return hexFromRGB(
		int(float64(r)*alpha+255*(1-alpha)+0.5),
		int(float64(g)*alpha+255*(1-alpha)+0.5),
		int(float64(b)*alpha+255*(1-alpha)+0.5),
	)
}

// shadeDark 把颜色压深，用于浅底上的文字色。
func shadeDark(hex string, ratio float64) string {
	r, g, b, ok := parseRGB(hex)
	if !ok {
		return ""
	}
	return hexFromRGB(
		int(float64(r)*(1-ratio)+15*ratio+0.5),
		int(float64(g)*(1-ratio)+23*ratio+0.5),
		int(float64(b)*(1-ratio)+42*ratio+0.5),
	)
}

var tagPalette = []string{"#1d4ed8", "#7e22ce", "#be123c", "#b45309", "#0f766e", "#4338ca", "#a21caf", "#c2410c", "#0369a1", "#15803d", "#a16207", "#9f1239"}

func tagColorFor(name string) string {
	name = strings.TrimSpace(name)
	if name == "" {
		return ""
	}
	var h uint32
	for _, r := range name {
		h = h*31 + uint32(r)
	}
	return tagPalette[int(h%uint32(len(tagPalette)))]
}

func statusColorOf(key string) string {
	for _, s := range StatusList {
		if s.Key == key {
			return s.Color
		}
	}
	return "#94a3b8"
}

func tintAlpha(tints map[string]tintSpec, key string) (string, float64) {
	if t, ok := tints[key]; ok && t.Color != "" {
		a := t.Alpha
		if a <= 0 {
			a = 0.1
		}
		return t.Color, a
	}
	return statusColorOf(key), 0.1
}

// buildStyledWorkbook 多 sheet + 字体色 / 填充色。
func buildStyledWorkbook(sheets []SheetSpec) ([]byte, error) {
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

	// 样式表：font / fill / xf 去重
	type fontDef struct {
		Color string
		Bold  bool
	}
	type combo struct {
		Font fontDef
		Fill string
	}
	fontIndex := map[fontDef]int{}
	fillIndex := map[string]int{}
	var fonts []fontDef
	var fills []string
	var combos []combo
	comboIndex := map[combo]int{}

	addFont := func(f fontDef) int {
		if i, ok := fontIndex[f]; ok {
			return i
		}
		fontIndex[f] = len(fonts)
		fonts = append(fonts, f)
		return len(fonts) - 1
	}
	addFill := func(color string) int {
		if color == "" {
			return 0
		}
		if i, ok := fillIndex[color]; ok {
			return i
		}
		fillIndex[color] = len(fills) + 2
		fills = append(fills, color)
		return fillIndex[color]
	}
	addCombo := func(f fontDef, fill string) int {
		c := combo{Font: f, Fill: fill}
		if i, ok := comboIndex[c]; ok {
			return i
		}
		comboIndex[c] = len(combos)
		combos = append(combos, c)
		return len(combos) - 1
	}

	// 默认样式与表头样式
	addCombo(fontDef{Color: "#1F2937"}, "")
	addCombo(fontDef{Color: "#334155", Bold: true}, "#EEF2F8")

	for _, sh := range sheets {
		for _, row := range sh.Rows {
			for _, cell := range row {
				addCombo(fontDef{Color: cell.FontColor, Bold: cell.Bold}, cell.Fill)
			}
		}
	}

	// 先把所有 combo 用到的 font / fill 注册好，再写 counts
	for _, c := range combos {
		addFont(c.Font)
		addFill(c.Fill)
	}

	var sx strings.Builder
	sx.WriteString(`<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">`)
	sx.WriteString(fmt.Sprintf(`<fonts count="%d">`, len(fonts)))
	for _, f := range fonts {
		bold := ""
		if f.Bold {
			bold = "<b/>"
		}
		color := f.Color
		if color == "" {
			color = "#1F2937"
		}
		sx.WriteString(fmt.Sprintf(`<font>%s<sz val="11"/><color rgb="FF%s"/><name val="等线"/></font>`, bold, normHex(color)))
	}
	sx.WriteString(`</fonts>`)
	sx.WriteString(fmt.Sprintf(`<fills count="%d">`, len(fills)+2))
	sx.WriteString(`<fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>`)
	for _, c := range fills {
		sx.WriteString(fmt.Sprintf(`<fill><patternFill patternType="solid"><fgColor rgb="FF%s"/><bgColor indexed="64"/></patternFill></fill>`, normHex(c)))
	}
	sx.WriteString(`</fills>`)
	sx.WriteString(`<borders count="2"><border><left/><right/><top/><bottom/><diagonal/></border><border><left/><right/><top/><bottom style="thin"><color rgb="FFD9E1EC"/></bottom><diagonal/></border></borders>`)
	sx.WriteString(`<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>`)
	sx.WriteString(fmt.Sprintf(`<cellXfs count="%d">`, len(combos)))
	for i, c := range combos {
		border := 0
		align := ""
		if i == 0 || i == 1 {
			border = 1
			align = `<alignment vertical="center"/>`
			if i == 1 {
				align = `<alignment horizontal="center" vertical="center"/>`
			}
		}
		sx.WriteString(fmt.Sprintf(`<xf numFmtId="0" fontId="%d" fillId="%d" borderId="%d" xfId="0" applyFont="1" applyFill="1" applyBorder="1">%s</xf>`,
			fontIndex[c.Font], fillIndex[c.Fill], border, align))
	}
	sx.WriteString(`</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>`)

	// 内容类型
	var ct strings.Builder
	ct.WriteString(`<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>`)
	for i := range sheets {
		ct.WriteString(fmt.Sprintf(`<Override PartName="/xl/worksheets/sheet%d.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>`, i+1))
	}
	ct.WriteString(`<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>`)
	if err := add("[Content_Types].xml", ct.String()); err != nil {
		return nil, err
	}
	if err := add("_rels/.rels", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>`); err != nil {
		return nil, err
	}

	var wb, rels strings.Builder
	wb.WriteString(`<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>`)
	rels.WriteString(`<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">`)
	for i, sh := range sheets {
		wb.WriteString(fmt.Sprintf(`<sheet name="%s" sheetId="%d" r:id="rId%d"/>`, xmlEscape(sh.Name), i+1, i+1))
		rels.WriteString(fmt.Sprintf(`<Relationship Id="rId%d" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet%d.xml"/>`, i+1, i+1))
	}
	wb.WriteString(`</sheets></workbook>`)
	rels.WriteString(fmt.Sprintf(`<Relationship Id="rId%d" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>`, len(sheets)+1))
	if err := add("xl/workbook.xml", wb.String()); err != nil {
		return nil, err
	}
	if err := add("xl/_rels/workbook.xml.rels", rels.String()); err != nil {
		return nil, err
	}
	if err := add("xl/styles.xml", sx.String()); err != nil {
		return nil, err
	}

	for si, sh := range sheets {
		var sb strings.Builder
		sb.WriteString(`<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>
<sheetFormatPr defaultRowHeight="18"/>`)
		if len(sh.Widths) > 0 {
			sb.WriteString("<cols>")
			for i, w := range sh.Widths {
				if i >= len(sh.Headers) {
					break
				}
				sb.WriteString(fmt.Sprintf(`<col min="%d" max="%d" width="%d" customWidth="1"/>`, i+1, i+1, w))
			}
			sb.WriteString("</cols>")
		}
		sb.WriteString("<sheetData>")
		sb.WriteString(`<row r="1" ht="24" customHeight="1">`)
		for i, h := range sh.Headers {
			idx := addCombo(fontDef{Color: "#334155", Bold: true}, "#EEF2F8")
			sb.WriteString(fmt.Sprintf(`<c r="%s1" s="%d" t="inlineStr"><is><t>%s</t></is></c>`, colName(i), idx, xmlEscape(h)))
		}
		sb.WriteString("</row>")
		for ri, row := range sh.Rows {
			r := ri + 2
			sb.WriteString(fmt.Sprintf(`<row r="%d">`, r))
			for ci, cell := range row {
				ref := colName(ci) + strconv.Itoa(r)
				st := addCombo(fontDef{Color: cell.FontColor, Bold: cell.Bold}, cell.Fill)
				if cell.Value == "" {
					sb.WriteString(fmt.Sprintf(`<c r="%s" s="%d"/>`, ref, st))
					continue
				}
				if isNumeric(cell.Value) {
					sb.WriteString(fmt.Sprintf(`<c r="%s" s="%d"><v>%s</v></c>`, ref, st, cell.Value))
					continue
				}
				sb.WriteString(fmt.Sprintf(`<c r="%s" s="%d" t="inlineStr"><is><t xml:space="preserve">%s</t></is></c>`, ref, st, xmlEscape(cell.Value)))
			}
			sb.WriteString("</row>")
		}
		sb.WriteString("</sheetData></worksheet>")
		if err := add(fmt.Sprintf("xl/worksheets/sheet%d.xml", si+1), sb.String()); err != nil {
			return nil, err
		}
	}

	if err := zw.Close(); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

// ---------- 三种业务表的样式化 Sheet ----------

func styledCell(value, font, fill string) StyledCell {
	return StyledCell{Value: value, FontColor: font, Fill: fill}
}

func styledAccountSheet(accounts []Account, tints map[string]tintSpec, withStyle bool) SheetSpec {
	sh := SheetSpec{Name: "账号管理", Headers: accountHeaders, Widths: []int{6, 16, 16, 12, 12, 16, 14, 18, 18, 18, 14, 12, 14, 14, 12, 24, 20, 20, 12}}
	for i, a := range accounts {
		flag := ""
		if a.RealNameNeedChange {
			flag = "需更换实名"
		}
		teamFont := tagColorFor(a.Team)
		hostKey := a.Team
		if hostKey == "" {
			hostKey = a.Host
		}
		hostFont := tagColorFor(hostKey)
		statusFont := shadeDark(statusColorOf(a.Status), 0.45)
		values := []string{
			strconv.Itoa(i + 1), a.CardNo, ownerDisplay(a.OwnerName), a.Source, a.Location,
			a.RealName, flag, a.DouyinName, a.UID, a.DouyinID, a.Guild,
			statusLabel[a.Status], remainHoursText(a.DeregisterDeadline),
			a.Team, a.Host, a.Remark, formatTime(a.CreatedAt), formatTime(a.UpdatedAt), a.CreatedBy,
		}
		row := make([]StyledCell, len(values))
		for ci, v := range values {
			if !withStyle {
				row[ci] = StyledCell{Value: v}
				continue
			}
			font, fill := "", ""
			switch {
			case ci >= 0 && ci <= 4:
				fill = "#EEF4FF"
			case ci >= 5 && ci <= 10:
				c, alpha := tintAlpha(tints, a.Status)
				fill = blendWhite(c, alpha)
			}
			switch ci {
			case 6:
				if v != "" {
					font = "#B45309"
				}
			case 11:
				font = statusFont
			case 13:
				font = teamFont
			case 14:
				font = hostFont
			}
			row[ci] = StyledCell{Value: v, FontColor: font, Fill: fill, Bold: ci == 11}
		}
		sh.Rows = append(sh.Rows, row)
	}
	return sh
}

func styledRecordSheet(name string, recs []AcctRecord, tints map[string]tintSpec, withStyle bool) SheetSpec {
	sh := SheetSpec{Name: name, Headers: recordHeaders, Widths: []int{6, 12, 16, 16, 10, 10, 14, 12, 18, 18, 18, 14, 12, 14, 12, 20}}
	for i, rec := range recs {
		a := rec.Account
		flag := ""
		if a.RealNameNeedChange {
			flag = "需更换实名"
		}
		hostKey := a.Team
		if hostKey == "" {
			hostKey = a.Host
		}
		values := []string{
			strconv.Itoa(i + 1), rec.Date, a.CardNo, ownerDisplay(a.OwnerName), a.Source, a.Location,
			a.RealName, flag, a.DouyinName, a.UID, a.DouyinID, a.Guild,
			statusLabel[a.Status], a.Team, a.Host, formatTime(a.CreatedAt),
		}
		row := make([]StyledCell, len(values))
		for ci, v := range values {
			if !withStyle {
				row[ci] = StyledCell{Value: v}
				continue
			}
			font, fill := "", ""
			switch {
			case ci >= 2 && ci <= 5:
				fill = "#EEF4FF"
			case ci >= 6 && ci <= 11:
				c, alpha := tintAlpha(tints, a.Status)
				fill = blendWhite(c, alpha)
			}
			switch ci {
			case 7:
				if v != "" {
					font = "#B45309"
				}
			case 12:
				font = shadeDark(statusColorOf(a.Status), 0.45)
			case 13:
				font = tagColorFor(a.Team)
			case 14:
				font = tagColorFor(hostKey)
			}
			row[ci] = StyledCell{Value: v, FontColor: font, Fill: fill, Bold: ci == 12}
		}
		sh.Rows = append(sh.Rows, row)
	}
	return sh
}