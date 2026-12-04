package com.tanbo.account.model;

import com.tanbo.account.util.UiUtil;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * 账号对象，字段与 API.md 第 3 节完全一致。
 * 除 id / 时间 / 操作者外，其余字段都可能为空串。
 */
public class Account {
    public String id = "";
    public String cardNo = "";          // 手机卡号
    public String ownerName = "";       // 号卡实名人（存纯姓名）
    public String source = "";          // 来源
    public String location = "";        // 位置
    public String realName = "";        // 抖音实名
    public boolean realNameNeedChange;   // true = 抖音实名需更换
    public String douyinName = "";      // 抖音名
    public String uid = "";             // UID
    public String douyinId = "";        // 抖音号
    public String guild = "";           // 公会
    public String status = "";          // 账号状态 key
    public String team = "";            // 所属团队（空串 = 未分团）
    public String host = "";            // 账号主持
    public String remark = "";          // 备注
    public int deregisterHours;          // 注销倒计时小时数（已注销时有效）
    public String deregisterDeadline = ""; // 注销倒计时到期时间（RFC3339，空 = 无倒计时）
    public String createdAt = "";
    public String updatedAt = "";
    public String createdBy = "";
    public String updatedBy = "";

    public static Account from(JSONObject o) {
        Account a = new Account();
        if (o == null) {
            return a;
        }
        a.id = o.optString("id", "");
        a.cardNo = o.optString("cardNo", "");
        a.ownerName = o.optString("ownerName", "");
        a.source = o.optString("source", "");
        a.location = o.optString("location", "");
        a.realName = o.optString("realName", "");
        a.realNameNeedChange = o.optBoolean("realNameNeedChange", false);
        a.douyinName = o.optString("douyinName", "");
        a.uid = o.optString("uid", "");
        a.douyinId = o.optString("douyinId", "");
        a.guild = o.optString("guild", "");
        a.status = o.optString("status", "");
        a.team = o.optString("team", "");
        a.host = o.optString("host", "");
        a.remark = o.optString("remark", "");
        a.deregisterHours = o.optInt("deregisterHours", 0);
        a.deregisterDeadline = o.optString("deregisterDeadline", "");
        a.createdAt = o.optString("createdAt", "");
        a.updatedAt = o.optString("updatedAt", "");
        a.createdBy = o.optString("createdBy", "");
        a.updatedBy = o.optString("updatedBy", "");
        return a;
    }

    /** 新增 / 修改请求体：只包含可写字段（不含 id、时间、操作者） */
    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("cardNo", safe(cardNo));
            o.put("ownerName", safe(ownerName));
            o.put("source", safe(source));
            o.put("location", safe(location));
            o.put("realName", safe(realName));
            // 必须回传，否则编辑其他字段会把「需更换实名」标记清掉
            o.put("realNameNeedChange", realNameNeedChange);
            o.put("douyinName", safe(douyinName));
            o.put("uid", safe(uid));
            o.put("douyinId", safe(douyinId));
            o.put("guild", safe(guild));
            o.put("status", safe(status));
            o.put("team", safe(team));
            o.put("host", safe(host));
            o.put("remark", safe(remark));
            // 回传小时数，避免整体覆盖时把已有倒计时重置为 168 小时
            o.put("deregisterHours", deregisterHours);
        } catch (JSONException ignored) {
            // JSONObject.put 不会因字符串失败，这里仅做编译期兜底
        }
        return o;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    /** 浅拷贝：修改前复制一份，避免请求失败时污染列表中的对象 */
    public Account copy() {
        Account a = new Account();
        a.id = id;
        a.cardNo = cardNo;
        a.ownerName = ownerName;
        a.source = source;
        a.location = location;
        a.realName = realName;
        a.realNameNeedChange = realNameNeedChange;
        a.douyinName = douyinName;
        a.uid = uid;
        a.douyinId = douyinId;
        a.guild = guild;
        a.status = status;
        a.team = team;
        a.host = host;
        a.remark = remark;
        a.deregisterHours = deregisterHours;
        a.deregisterDeadline = deregisterDeadline;
        a.createdAt = createdAt;
        a.updatedAt = updatedAt;
        a.createdBy = createdBy;
        a.updatedBy = updatedBy;
        return a;
    }

    /** 界面显示用：号卡实名人统一带【名下】。 */
    public String ownerDisplay() {
        String s = ownerName == null ? "" : ownerName.trim();
        for (;;) {
            if (s.endsWith("【名下】")) {
                s = s.substring(0, s.length() - 4).trim();
                continue;
            }
            if (s.endsWith("名下")) {
                s = s.substring(0, s.length() - 2).trim();
                continue;
            }
            break;
        }
        return s.isEmpty() ? "" : s + "【名下】";
    }

    public String label() {
        return safe(cardNo) + " / " + safe(ownerName);
    }

    /** 是否已注销 */
    public boolean isDeleted() {
        return "deleted".equals(status);
    }

    /** 注销倒计时到期时间（毫秒），无法解析返回 0 */
    public long deregisterDeadlineMillis() {
        return UiUtil.parseServerTime(deregisterDeadline);
    }

    /** 注销日期 = 到期时间 - 小时数；无法推算时返回空串 */
    public String deregisterDate() {
        long deadline = deregisterDeadlineMillis();
        if (deadline <= 0 || deregisterHours <= 0) {
            return "";
        }
        return UiUtil.formatDate(deadline - deregisterHours * 3600_000L);
    }

    /** 剩余注销小时数（向上取整，最小 0）；无倒计时返回 -1 */
    public int deregisterRemainHours() {
        long deadline = deregisterDeadlineMillis();
        if (deadline <= 0) {
            return -1;
        }
        long remain = deadline - System.currentTimeMillis();
        if (remain <= 0) {
            return 0;
        }
        return (int) ((remain + 3599_999L) / 3600_000L);
    }

    /** 列表次要信息：抖音实名 · UID · 抖音号 */
    public String douyinSummary(String placeholder) {
        String p = placeholder == null ? "-" : placeholder;
        return (safe(realName).isEmpty() ? p : realName) + " · "
                + (safe(uid).isEmpty() ? p : uid) + " · "
                + (safe(douyinId).isEmpty() ? p : douyinId);
    }
}
