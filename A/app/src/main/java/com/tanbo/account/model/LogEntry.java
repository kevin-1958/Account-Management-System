package com.tanbo.account.model;

import org.json.JSONObject;

/** 操作日志，字段与 API.md 第 5 节一致 */
public class LogEntry {
    public String id = "";
    public String type = "";
    public String operator = "";
    public String accountId = "";
    public String accountLabel = "";
    public String detail = "";
    public String createdAt = "";

    public static LogEntry from(JSONObject o) {
        LogEntry e = new LogEntry();
        if (o == null) {
            return e;
        }
        e.id = o.optString("id", "");
        e.type = o.optString("type", "");
        e.operator = o.optString("operator", "");
        e.accountId = o.optString("accountId", "");
        e.accountLabel = o.optString("accountLabel", "");
        e.detail = o.optString("detail", "");
        e.createdAt = o.optString("createdAt", "");
        return e;
    }
}
