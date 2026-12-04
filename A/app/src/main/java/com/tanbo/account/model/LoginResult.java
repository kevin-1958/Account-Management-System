package com.tanbo.account.model;

import org.json.JSONObject;

/** 登录接口返回 */
public class LoginResult {
    public String token = "";
    public String expireAt = "";
    public User user = new User();

    public static LoginResult from(JSONObject data) {
        LoginResult r = new LoginResult();
        if (data == null) {
            return r;
        }
        r.token = data.optString("token", "");
        r.expireAt = data.optString("expireAt", "");
        r.user = User.from(data.optJSONObject("user"));
        return r;
    }
}
