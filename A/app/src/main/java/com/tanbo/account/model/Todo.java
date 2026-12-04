package com.tanbo.account.model;

import org.json.JSONObject;

/**
 * 账号交接待办：某个团队在某个日期前需要若干个号。
 * 对应服务端 GET /api/todos 列表元素与 POST/PUT 的 data。
 */
public class Todo {

    /** 待完成 */
    public static final String STATUS_PENDING = "pending";
    /** 已完成 */
    public static final String STATUS_DONE = "done";

    public String id = "";
    public String team = "";
    public int count;
    /** 需要日期，格式 yyyy-MM-dd */
    public String needDate = "";
    public String note = "";
    /** pending / done */
    public String status = STATUS_PENDING;
    public String createdAt = "";
    public String createdBy = "";
    public String completedAt = "";
    public String completedBy = "";

    public static Todo from(JSONObject o) {
        Todo t = new Todo();
        if (o == null) {
            return t;
        }
        t.id = o.optString("id", "");
        t.team = o.optString("team", "");
        t.count = o.optInt("count", 0);
        t.needDate = o.optString("needDate", "");
        t.note = o.optString("note", "");
        t.status = o.optString("status", STATUS_PENDING);
        t.createdAt = o.optString("createdAt", "");
        t.createdBy = o.optString("createdBy", "");
        t.completedAt = o.optString("completedAt", "");
        t.completedBy = o.optString("completedBy", "");
        return t;
    }

    /** 是否已完成（只有 done 视为完成，其余按 pending 处理） */
    public boolean isDone() {
        return STATUS_DONE.equals(status);
    }

    /** 团队名为空时显示为「未分团」 */
    public String displayTeam() {
        return team == null || team.isEmpty() ? "" : team;
    }
}
