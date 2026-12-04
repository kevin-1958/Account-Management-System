package com.tanbo.account.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 元数据：团队、主持、来源、状态定义 */
public class Meta {
    public String title = "";
    public String version = "";
    public List<String> teams = new ArrayList<>();
    public List<String> hosts = new ArrayList<>();
    public List<String> sources = new ArrayList<>();
    public List<StatusDef> statuses = new ArrayList<>();

    public static Meta from(JSONObject data) {
        Meta m = new Meta();
        if (data == null) {
            return m;
        }
        m.title = data.optString("title", "");
        m.version = data.optString("version", "");
        m.teams = stringList(data.optJSONArray("teams"));
        m.hosts = stringList(data.optJSONArray("hosts"));
        m.sources = stringList(data.optJSONArray("sources"));
        JSONArray arr = data.optJSONArray("statuses");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    m.statuses.add(StatusDef.from(o));
                }
            }
        }
        return m;
    }

    private static List<String> stringList(JSONArray arr) {
        List<String> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "");
                if (s != null && !s.isEmpty()) {
                    list.add(s);
                }
            }
        }
        return list;
    }

    /** 按 key 查状态定义，找不到返回 null */
    public StatusDef findStatus(String key) {
        if (key == null) {
            return null;
        }
        for (StatusDef s : statuses) {
            if (key.equals(s.key)) {
                return s;
            }
        }
        return null;
    }

    public int statusIndex(String key) {
        for (int i = 0; i < statuses.size(); i++) {
            if (statuses.get(i).key.equals(key)) {
                return i;
            }
        }
        return -1;
    }
}
