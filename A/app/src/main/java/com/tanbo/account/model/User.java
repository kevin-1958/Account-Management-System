package com.tanbo.account.model;

import org.json.JSONObject;

/** 登录用户 */
public class User {
    public String id = "";
    public String username = "";
    public String name = "";
    public String role = "";

    public static User from(JSONObject o) {
        User u = new User();
        if (o == null) {
            return u;
        }
        u.id = o.optString("id", "");
        u.username = o.optString("username", "");
        u.name = o.optString("name", "");
        u.role = o.optString("role", "");
        return u;
    }

    public String displayName() {
        return name == null || name.isEmpty() ? username : name;
    }
}
