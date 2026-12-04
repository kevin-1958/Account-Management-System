package com.tanbo.account.model;

import org.json.JSONObject;

/** 团队（含主持），对应 GET /api/teams/full 的元素 */
public class Team {
    public String name = "";
    public String leader = "";
    public String createdAt = "";

    public static Team from(JSONObject o) {
        Team t = new Team();
        if (o == null) {
            return t;
        }
        t.name = o.optString("name", "");
        t.leader = o.optString("leader", "");
        t.createdAt = o.optString("createdAt", "");
        return t;
    }
}
