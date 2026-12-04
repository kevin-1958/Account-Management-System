package main

import (
	"errors"
	"fmt"
)

// seedDemoData 写入一批演示账号，方便第一次打开界面时看到完整效果。
// 只有数据库为空时才会写入，正式使用可忽略或删除这些记录。
func seedDemoData(s *Store) error {
	return s.Write(func(db *DB) error {
		if len(db.Accounts) > 0 {
			return errors.New("已有账号数据，跳过演示数据")
		}
		for _, t := range []string{"一组", "二组", "三组"} {
			if !teamExists(db, t) {
				db.Teams = append(db.Teams, Team{Name: t, CreatedAt: now()})
			}
		}
		owners := []string{"张伟", "王芳", "李强", "刘洋", "陈静", "杨帆", "赵磊", "黄敏", "周涛", "吴霞",
			"徐鹏", "孙丽", "马超", "朱琳", "胡军", "郭燕", "何平", "高翔", "林雪", "罗刚",
			"郑爽", "梁宇", "谢婷", "韩冰", "唐宁", "冯浩", "于洁", "董伟", "萧然", "程梅",
			"曹阳", "庞博", "袁莉", "苏杭", "潘峰", "杜娟", "戴维", "钟琴", "汪洋", "田甜",
			"任杰", "姜涛", "范冰", "方圆", "石磊", "姚明", "谭松"}
		teams := []string{"一组", "二组", "三组", ""}
		hosts := []string{"小张", "小李", "小王", "小赵", "小周"}
		statuses := []string{"using", "using", "using", "new", "wait_reg", "wait_real", "wait_del", "deleted", "banned", "other"}
		sources := []string{"营业厅", "代办", "自购"}
		guilds := []string{"星火公会", "远航公会", "无"}

		for i, owner := range owners {
			team := teams[i%len(teams)]
			host := ""
			if team != "" {
				host = hosts[i%len(hosts)]
			}
			status := statuses[i%len(statuses)]
			cardNo := fmt.Sprintf("139%08d", 10000000+i)
			acc := Account{
				ID:         newID(db, "A"),
				CardNo:     cardNo,
				OwnerName:  owner,
				Source:     sources[i%len(sources)],
				Location:   fmt.Sprintf("%s-%02d号手机", string(rune('A'+i%4)), i%20+1),
				RealName:   owner,
				DouyinName: fmt.Sprintf("团播·%s%02d", hostOr(host), i%10),
				UID:        fmt.Sprintf("7100%07d", i*37+11),
				DouyinID:   fmt.Sprintf("tb_%s%02d", hostOr(host), i%10),
				Guild:      guilds[i%len(guilds)],
				Status:     status,
				Team:       team,
				Host:       host,
				Remark:     "",
				CreatedAt:  now(),
				UpdatedAt:  now(),
				CreatedBy:  "admin",
				UpdatedBy:  "admin",
			}
			if i%5 == 0 {
				acc.Remark = "备用卡"
			}
			db.Accounts = append(db.Accounts, acc)
		}
		appendLog(db, "create", "admin", "", "", fmt.Sprintf("写入演示数据 %d 条", len(owners)))
		return nil
	})
}

func hostOr(host string) string {
	if host == "" {
		return "未分团"
	}
	return host
}
