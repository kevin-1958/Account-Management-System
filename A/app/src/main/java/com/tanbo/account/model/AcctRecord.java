package com.tanbo.account.model;

import org.json.JSONObject;

/**
 * 账号注销 / 新增账号记录（独立快照表），对应 GET /api/records/{kind} 的元素：
 * {id, date, account:{...}, createdAt, createdBy}
 */
public class AcctRecord {
    public String id = "";
    public String date = "";
    public Account account = new Account();
    public String createdAt = "";
    public String createdBy = "";

    public static AcctRecord from(JSONObject o) {
        AcctRecord r = new AcctRecord();
        if (o == null) {
            return r;
        }
        r.id = o.optString("id", "");
        r.date = o.optString("date", "");
        r.account = Account.from(o.optJSONObject("account"));
        r.createdAt = o.optString("createdAt", "");
        r.createdBy = o.optString("createdBy", "");
        return r;
    }
}
