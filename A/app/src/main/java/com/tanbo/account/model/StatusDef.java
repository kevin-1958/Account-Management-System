package com.tanbo.account.model;

import org.json.JSONObject;

/** 账号状态定义（来自 /api/meta 的 statuses 数组） */
public class StatusDef {
    public String key = "";
    public String label = "";
    public String color = "";

    public static StatusDef from(JSONObject o) {
        StatusDef d = new StatusDef();
        if (o == null) {
            return d;
        }
        d.key = o.optString("key", "");
        d.label = o.optString("label", "");
        d.color = o.optString("color", "");
        return d;
    }
}
