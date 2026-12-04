package com.tanbo.account.net;

import android.content.Context;

import com.tanbo.account.data.Session;
import com.tanbo.account.model.Account;
import com.tanbo.account.model.AcctRecord;
import com.tanbo.account.model.LogEntry;
import com.tanbo.account.model.LoginResult;
import com.tanbo.account.model.Meta;
import com.tanbo.account.model.Page;
import com.tanbo.account.model.Team;
import com.tanbo.account.model.Todo;
import com.tanbo.account.model.User;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 团播账号管理系统 HTTP 接口封装（与 D/docs/API.md 一一对应）。
 * 所有方法均为阻塞调用，必须在子线程中执行（见 util.Async）。
 * 失败统一抛 {@link ApiException}(code, msg)。
 */
public final class ApiClient {

    private static final int CONNECT_TIMEOUT = 8000;
    private static final int READ_TIMEOUT = 20000;

    /** 服务端默认端口 */
    public static final int DEFAULT_PORT = 19180;

    private static final String METHOD_GET = "GET";
    private static final String METHOD_POST = "POST";
    private static final String METHOD_PUT = "PUT";
    private static final String METHOD_DELETE = "DELETE";

    private static volatile ApiClient instance;

    private final Session session;
    private Meta cachedMeta;
    private long cachedMetaAt;

    private ApiClient(Session session) {
        this.session = session;
    }

    public static ApiClient get(Context context) {
        if (instance == null) {
            synchronized (ApiClient.class) {
                if (instance == null) {
                    instance = new ApiClient(Session.get(context));
                }
            }
        }
        return instance;
    }

    public Session session() {
        return session;
    }

    // ------------------------------------------------------------------
    // 地址处理
    // ------------------------------------------------------------------

    /**
     * 规范化服务器地址：补 http://、去掉末尾斜杠、缺省端口时补 19180。
     * 支持手动输入「IP:端口」「IP」「http://IP:端口」。
     */
    public static String normalizeBaseUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return "";
        }
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "http://" + s;
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        int scheme = s.indexOf("://");
        String rest = scheme >= 0 ? s.substring(scheme + 3) : s;
        if (!rest.contains("/") && !rest.contains(":") && !rest.contains("]")) {
            s = s + ":" + DEFAULT_PORT;
        }
        return s;
    }

    public static boolean isValidBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isEmpty()) {
            return false;
        }
        try {
            URL url = new URL(baseUrl);
            String host = url.getHost();
            return host != null && !host.isEmpty();
        } catch (MalformedURLException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // 鉴权
    // ------------------------------------------------------------------

    /** POST /api/auth/login */
    public LoginResult login(String username, String password) throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("username", username);
            body.put("password", password);
            body.put("device", "android");
        } catch (JSONException ignored) {
            // 字符串写入不会失败
        }
        JSONObject data = object(METHOD_POST, "/api/auth/login", null, body);
        return LoginResult.from(data);
    }

    /** POST /api/auth/logout */
    public void logout() throws ApiException {
        call(METHOD_POST, "/api/auth/logout", null, null);
    }

    /** GET /api/auth/me */
    public User me() throws ApiException {
        JSONObject data = object(METHOD_GET, "/api/auth/me", null, null);
        return User.from(data.optJSONObject("user"));
    }

    /** POST /api/auth/password，返回服务端下发的新 token（旧 token 立即失效） */
    public String changePassword(String oldPassword, String newPassword) throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("oldPassword", oldPassword);
            body.put("newPassword", newPassword);
        } catch (JSONException ignored) {
            // 字符串写入不会失败
        }
        JSONObject data = object(METHOD_POST, "/api/auth/password", null, body);
        return data.optString("token", "");
    }

    // ------------------------------------------------------------------
    // 元数据
    // ------------------------------------------------------------------

    /** GET /api/meta，内存缓存 60 秒 */
    public Meta meta() throws ApiException {
        return meta(false);
    }

    public Meta meta(boolean force) throws ApiException {
        if (!force && cachedMeta != null
                && System.currentTimeMillis() - cachedMetaAt < 60_000L) {
            return cachedMeta;
        }
        JSONObject data = object(METHOD_GET, "/api/meta", null, null);
        Meta meta = Meta.from(data);
        cachedMeta = meta;
        cachedMetaAt = System.currentTimeMillis();
        return meta;
    }

    /** 团队等元数据变化后调用，使下次 meta() 重新拉取 */
    public void invalidateMeta() {
        cachedMeta = null;
        cachedMetaAt = 0L;
    }

    // ------------------------------------------------------------------
    // 账号
    // ------------------------------------------------------------------

    /**
     * GET /api/accounts
     *
     * @param keyword 全局模糊搜索（卡号/机主/抖音名/UID/抖音号/团队/主持/备注）
     * @param status  状态 key，空串表示全部
     * @param team    团队精确匹配，__none__ 表示未分团，空串表示全部
     */
    public Page<Account> listAccounts(String keyword, String status, String team,
                                      int page, int pageSize) throws ApiException {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("keyword", keyword);
        query.put("status", status);
        query.put("team", team);
        query.put("sort", "default");
        query.put("page", String.valueOf(page));
        query.put("pageSize", String.valueOf(pageSize));
        JSONObject data = object(METHOD_GET, "/api/accounts", query, null);

        Page<Account> result = new Page<>();
        result.total = data.optInt("total", 0);
        result.page = data.optInt("page", page);
        result.pageSize = data.optInt("pageSize", pageSize);
        JSONArray arr = data.optJSONArray("list");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    result.list.add(Account.from(o));
                }
            }
        }
        return result;
    }

    /** GET /api/accounts/{id} */
    public Account getAccount(String id) throws ApiException {
        JSONObject data = object(METHOD_GET, "/api/accounts/" + encodePath(id), null, null);
        // data 可能直接是账号对象
        if (data.has("id")) {
            return Account.from(data);
        }
        JSONObject account = data.optJSONObject("account");
        return Account.from(account);
    }

    /** POST /api/accounts */
    public Account createAccount(Account account) throws ApiException {
        JSONObject data = object(METHOD_POST, "/api/accounts", null, account.toJson());
        return Account.from(data);
    }

    /** PUT /api/accounts/{id} */
    public Account updateAccount(Account account) throws ApiException {
        JSONObject data = object(METHOD_PUT, "/api/accounts/" + encodePath(account.id),
                null, account.toJson());
        return Account.from(data);
    }

    /** DELETE /api/accounts/{id} */
    public void deleteAccount(String id) throws ApiException {
        call(METHOD_DELETE, "/api/accounts/" + encodePath(id), null, null);
    }

    /** POST /api/accounts/batch-delete，返回删除数量 */
    public int batchDelete(List<String> ids) throws ApiException {
        JSONArray arr = new JSONArray();
        if (ids != null) {
            for (String id : ids) {
                if (id != null && !id.isEmpty()) {
                    arr.put(id);
                }
            }
        }
        JSONObject body = new JSONObject();
        try {
            body.put("ids", arr);
        } catch (JSONException ignored) {
            // JSONArray 写入不会失败
        }
        JSONObject data = object(METHOD_POST, "/api/accounts/batch-delete", null, body);
        return data.optInt("deleted", 0);
    }

    // ------------------------------------------------------------------
    // 账号交接
    // ------------------------------------------------------------------

    /**
     * POST /api/handovers，返回被更新的账号数量。
     * toTeam / toHost 传空串表示「不修改」，传 "__none__" 表示清空（收回未分团 / 清空主持）。
     */
    public int handover(List<String> ids, String toTeam, String toHost, String remark)
            throws ApiException {
        JSONArray arr = new JSONArray();
        if (ids != null) {
            for (String id : ids) {
                if (id != null && !id.isEmpty()) {
                    arr.put(id);
                }
            }
        }
        JSONObject body = new JSONObject();
        try {
            body.put("ids", arr);
            body.put("toTeam", toTeam == null ? "" : toTeam);
            body.put("toHost", toHost == null ? "" : toHost);
            body.put("remark", remark == null ? "" : remark);
        } catch (JSONException ignored) {
            // 不会失败
        }
        JSONObject data = object(METHOD_POST, "/api/handovers", null, body);
        return data.optInt("updated", 0);
    }

    // ------------------------------------------------------------------
    // 账号交接待办
    // ------------------------------------------------------------------

    /**
     * GET /api/todos，服务端已排序（未完成在前，再按需要日期）；
     * 客户端按返回顺序展示，不做本地重排。
     */
    public List<Todo> listTodos() throws ApiException {
        JSONObject data = object(METHOD_GET, "/api/todos", null, null);
        JSONArray arr = data.optJSONArray("todos");
        List<Todo> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    list.add(Todo.from(o));
                }
            }
        }
        return list;
    }

    /**
     * POST /api/todos，返回新建的待办。
     *
     * @param team     团队名（必填）
     * @param count    需要号的个数 1-999
     * @param needDate 需要日期 yyyy-MM-dd
     * @param note     备注（可选，最多 200 字）
     */
    public Todo createTodo(String team, int count, String needDate, String note)
            throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("team", team == null ? "" : team);
            body.put("count", count);
            body.put("needDate", needDate == null ? "" : needDate);
            body.put("note", note == null ? "" : note);
        } catch (JSONException ignored) {
            // 基础类型写入不会失败
        }
        JSONObject data = object(METHOD_POST, "/api/todos", null, body);
        return Todo.from(data);
    }

    /**
     * PUT /api/todos/{id}，切换完成状态。
     *
     * @param status pending / done
     * @return 更新后的待办
     */
    public Todo updateTodoStatus(String id, String status) throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("status", status == null ? Todo.STATUS_PENDING : status);
        } catch (JSONException ignored) {
            // 字符串写入不会失败
        }
        JSONObject data = object(METHOD_PUT, "/api/todos/" + encodePath(id), null, body);
        return Todo.from(data);
    }

    /** DELETE /api/todos/{id} */
    public void deleteTodo(String id) throws ApiException {
        call(METHOD_DELETE, "/api/todos/" + encodePath(id), null, null);
    }

    // ------------------------------------------------------------------
    // 操作日志
    // ------------------------------------------------------------------

    /**
     * GET /api/logs
     *
     * @param type all / create / update / delete / handover
     */
    public Page<LogEntry> listLogs(String type, String keyword, int page, int pageSize)
            throws ApiException {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("type", type == null || type.isEmpty() ? "all" : type);
        query.put("keyword", keyword);
        query.put("page", String.valueOf(page));
        query.put("pageSize", String.valueOf(pageSize));
        JSONObject data = object(METHOD_GET, "/api/logs", query, null);

        Page<LogEntry> result = new Page<>();
        result.total = data.optInt("total", 0);
        result.page = data.optInt("page", page);
        result.pageSize = data.optInt("pageSize", pageSize);
        JSONArray arr = data.optJSONArray("list");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    result.list.add(LogEntry.from(o));
                }
            }
        }
        return result;
    }

    // ------------------------------------------------------------------
    // 团队
    // ------------------------------------------------------------------

    /** GET /api/teams */
    public List<String> listTeams() throws ApiException {
        JSONArray data = array(METHOD_GET, "/api/teams", null, null);
        return toStringList(data);
    }

    /** GET /api/teams/full，含主持 */
    public List<Team> listTeamsFull() throws ApiException {
        JSONArray data = array(METHOD_GET, "/api/teams/full", null, null);
        return toTeamList(data);
    }

    /** POST /api/teams，返回最新团队名称列表 */
    public List<String> createTeam(String name, String leader) throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("name", name == null ? "" : name);
            body.put("leader", leader == null ? "" : leader);
        } catch (JSONException ignored) {
            // 不会失败
        }
        JSONArray data = array(METHOD_POST, "/api/teams", null, body);
        invalidateMeta();
        return toStringList(data);
    }

    /** 兼容旧调用：只给团队名 */
    public List<String> createTeam(String name) throws ApiException {
        return createTeam(name, "");
    }

    /**
     * PUT /api/teams/{oldName}，改名 / 换主持；服务端会同步该团队下所有账号的 team/host。
     *
     * @return 最新的团队列表（含主持）
     */
    public List<Team> updateTeam(String oldName, String name, String leader) throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("name", name == null ? "" : name);
            body.put("leader", leader == null ? "" : leader);
        } catch (JSONException ignored) {
            // 不会失败
        }
        JSONObject data = object(METHOD_PUT, "/api/teams/" + encodePath(oldName), null, body);
        invalidateMeta();
        return toTeamList(data.optJSONArray("teams"));
    }

    /** DELETE /api/teams/{name}，返回最新团队列表（服务端可能返回 null，此时返回空列表） */
    public List<String> deleteTeam(String name) throws ApiException {
        JSONArray data = array(METHOD_DELETE, "/api/teams/" + encodePath(name), null, null);
        invalidateMeta();
        return toStringList(data);
    }

    private static List<String> toStringList(JSONArray arr) {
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

    private static List<Team> toTeamList(JSONArray arr) {
        List<Team> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    list.add(Team.from(o));
                }
            }
        }
        return list;
    }

    // ------------------------------------------------------------------
    // 账号注销 / 新增账号记录
    // ------------------------------------------------------------------

    /**
     * GET /api/records/{kind}
     *
     * @param kind dereg（账号注销记录）/ reg（新增账号记录）
     */
    public Page<AcctRecord> listRecords(String kind, int page, int pageSize) throws ApiException {
        return listRecords(kind, "", page, pageSize);
    }

    /**
     * GET /api/records/{kind}，带关键字搜索
     *
     * @param kind dereg（账号注销记录）/ reg（新增账号记录）
     */
    public Page<AcctRecord> listRecords(String kind, String keyword, int page, int pageSize)
            throws ApiException {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("keyword", keyword);
        query.put("page", String.valueOf(page));
        query.put("pageSize", String.valueOf(pageSize));
        JSONObject data = object(METHOD_GET, "/api/records/" + encodePath(kind), query, null);

        Page<AcctRecord> result = new Page<>();
        result.total = data.optInt("total", 0);
        result.page = data.optInt("page", page);
        result.pageSize = data.optInt("pageSize", pageSize);
        JSONArray arr = data.optJSONArray("list");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    result.list.add(AcctRecord.from(o));
                }
            }
        }
        return result;
    }

    /** PUT /api/records/{kind}/{id}，只改记录快照，不影响当前账号 */
    public void updateRecord(String kind, String id, Account account) throws ApiException {
        call(METHOD_PUT, "/api/records/" + encodePath(kind) + "/" + encodePath(id),
                null, account == null ? new JSONObject() : account.toJson());
    }

    /** DELETE /api/records/{kind}/{id} */
    public void deleteRecord(String kind, String id) throws ApiException {
        call(METHOD_DELETE, "/api/records/" + encodePath(kind) + "/" + encodePath(id), null, null);
    }

    /**
     * GET /api/export?type=dereg-records|register-records，返回 xlsx 文件字节。
     *
     * @param kind dereg / reg
     */
    public byte[] exportRecords(String kind) throws ApiException {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("type", "dereg".equals(kind) ? "dereg-records" : "register-records");
        query.put("format", "xlsx");
        return download("/api/export", query);
    }

    /** 导出的默认文件名，如 团播账号注销记录_20250101_1200.xlsx */
    public String exportRecordsFileName(String kind) {
        String prefix = "dereg".equals(kind) ? "团播账号注销记录_" : "团播新增账号记录_";
        return prefix + new java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.CHINA)
                .format(new java.util.Date()) + ".xlsx";
    }

    // ------------------------------------------------------------------
    // 其他
    // ------------------------------------------------------------------

    /** GET /api/health（免鉴权），返回服务器信息 */
    public JSONObject health() throws ApiException {
        return object(METHOD_GET, "/api/health", null, null);
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    private JSONObject object(String method, String path, Map<String, String> query,
                              JSONObject body) throws ApiException {
        JSONObject root = call(method, path, query, body);
        JSONObject data = root.optJSONObject("data");
        return data == null ? new JSONObject() : data;
    }

    private JSONArray array(String method, String path, Map<String, String> query,
                            JSONObject body) throws ApiException {
        JSONObject root = call(method, path, query, body);
        JSONArray data = root.optJSONArray("data");
        return data == null ? new JSONArray() : data;
    }

    /**
     * 下载二进制内容（导出接口）。HTTP 状态码 &gt;= 400 时按统一响应包解析业务错误。
     */
    private byte[] download(String path, Map<String, String> query) throws ApiException {
        String base = session.getBaseUrl();
        if (base == null || base.trim().isEmpty()) {
            throw new ApiException(ApiException.CODE_NO_BASE_URL,
                    "未设置服务器地址，请返回登录页填写或扫描");
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(buildUrl(base, path, query));
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(METHOD_GET);
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,*/*");
            String token = session.getToken();
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            applyTrustAllIfNeeded(conn, base);

            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] payload = readBytes(stream);
            if (status >= 400) {
                String text = payload == null ? "" : new String(payload, StandardCharsets.UTF_8);
                int code = 9000;
                String msg = "";
                try {
                    JSONObject root = new JSONObject(text);
                    code = root.optInt("code", 9000);
                    msg = root.optString("msg", "");
                } catch (JSONException ignored) {
                    // 非 JSON 错误页，使用默认提示
                }
                if (msg == null || msg.isEmpty()) {
                    msg = defaultMessage(code, status);
                }
                throw new ApiException(code, msg, status);
            }
            if (payload == null || payload.length == 0) {
                throw new ApiException(ApiException.CODE_BAD_RESPONSE, "服务器返回的文件为空");
            }
            return payload;
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ApiException(ApiException.CODE_TIMEOUT,
                    "连接服务器超时，请检查服务器地址与局域网连接");
        } catch (MalformedURLException e) {
            throw new ApiException(ApiException.CODE_NO_BASE_URL, "服务器地址格式不正确");
        } catch (IOException e) {
            String detail = e.getMessage() == null ? "" : e.getMessage();
            throw new ApiException(ApiException.CODE_NETWORK,
                    "网络请求失败，请检查服务器是否已启动（" + detail + "）");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** 仅在「https + 用户开启信任自签名证书」时跳过证书与主机名校验 */
    private void applyTrustAllIfNeeded(HttpURLConnection conn, String base) {
        if (!(conn instanceof HttpsURLConnection)) {
            return;
        }
        if (base == null || !base.toLowerCase(java.util.Locale.ROOT).startsWith("https://")) {
            return;
        }
        if (!session.getTrustSelfSigned()) {
            return;
        }
        HttpsURLConnection https = (HttpsURLConnection) conn;
        SSLSocketFactory factory = trustAllSocketFactory();
        if (factory != null) {
            https.setSSLSocketFactory(factory);
        }
        https.setHostnameVerifier(TRUST_ALL_HOSTS);
    }

    private static volatile SSLSocketFactory trustAllFactory;

    private static SSLSocketFactory trustAllSocketFactory() {
        SSLSocketFactory factory = trustAllFactory;
        if (factory != null) {
            return factory;
        }
        synchronized (ApiClient.class) {
            factory = trustAllFactory;
            if (factory != null) {
                return factory;
            }
            try {
                TrustManager[] trustAll = new TrustManager[]{new X509TrustManager() {
                    @Override
                    public void checkClientTrusted(X509Certificate[] chain, String authType) {
                        // 信任所有客户端证书（自建 HTTPS 服务仅做传输加密）
                    }

                    @Override
                    public void checkServerTrusted(X509Certificate[] chain, String authType) {
                        // 信任所有服务端证书（自签名 / 私有 CA）
                    }

                    @Override
                    public X509Certificate[] getAcceptedIssuers() {
                        return new X509Certificate[0];
                    }
                }};
                SSLContext context = SSLContext.getInstance("TLS");
                context.init(null, trustAll, new SecureRandom());
                factory = context.getSocketFactory();
                trustAllFactory = factory;
            } catch (Exception e) {
                return null;
            }
        }
        return factory;
    }

    private static final HostnameVerifier TRUST_ALL_HOSTS = (hostname, sslSession) -> true;

    private static byte[] readBytes(InputStream input) throws IOException {
        if (input == null) {
            return new byte[0];
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        try {
            while ((read = input.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
        } finally {
            closeQuietly(input);
        }
        return buffer.toByteArray();
    }

    private JSONObject call(String method, String path, Map<String, String> query,
                            JSONObject body) throws ApiException {
        String base = session.getBaseUrl();
        if (base == null || base.trim().isEmpty()) {
            throw new ApiException(ApiException.CODE_NO_BASE_URL,
                    "未设置服务器地址，请返回登录页填写或扫描");
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(buildUrl(base, path, query));
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/json");
            String token = session.getToken();
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            applyTrustAllIfNeeded(conn, base);
            if (body != null) {
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(payload);
                    os.flush();
                } finally {
                    closeQuietly(os);
                }
            }

            int status = conn.getResponseCode();
            InputStream stream;
            if (status >= 400) {
                stream = conn.getErrorStream();
            } else {
                stream = conn.getInputStream();
            }
            String text = readAll(stream);

            JSONObject root = null;
            if (text != null && !text.trim().isEmpty()) {
                try {
                    root = new JSONObject(text);
                } catch (JSONException ignored) {
                    root = null;
                }
            }
            if (root == null) {
                if (status >= 400) {
                    throw new ApiException(9000, "服务器返回错误（HTTP " + status + "）", status);
                }
                throw new ApiException(ApiException.CODE_BAD_RESPONSE,
                        "服务器返回的数据无法解析，请确认地址指向团播账号服务", status);
            }

            int code = root.optInt("code", 0);
            String msg = root.optString("msg", "");
            if (code == 0 && status >= 400) {
                code = status == 401 ? 1004 : 9000;
            }
            if (code != 0) {
                if (msg == null || msg.isEmpty()) {
                    msg = defaultMessage(code, status);
                }
                throw new ApiException(code, msg, status);
            }
            return root;
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ApiException(ApiException.CODE_TIMEOUT,
                    "连接服务器超时，请检查服务器地址与局域网连接");
        } catch (MalformedURLException e) {
            throw new ApiException(ApiException.CODE_NO_BASE_URL, "服务器地址格式不正确");
        } catch (IOException e) {
            String detail = e.getMessage() == null ? "" : e.getMessage();
            throw new ApiException(ApiException.CODE_NETWORK,
                    "网络请求失败，请检查服务器是否已启动（" + detail + "）");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String buildUrl(String base, String path, Map<String, String> query)
            throws ApiException {
        StringBuilder sb = new StringBuilder(base);
        if (path == null || path.isEmpty()) {
            path = "/";
        }
        if (!path.startsWith("/")) {
            sb.append('/');
        }
        sb.append(path);
        if (query != null) {
            boolean first = true;
            for (Map.Entry<String, String> entry : query.entrySet()) {
                String value = entry.getValue();
                if (value == null || value.isEmpty()) {
                    continue;
                }
                sb.append(first ? '?' : '&');
                first = false;
                sb.append(encode(entry.getKey())).append('=').append(encode(value));
            }
        }
        return sb.toString();
    }

    private static String encode(String value) throws ApiException {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
        } catch (IOException e) {
            throw new ApiException(ApiException.CODE_NO_BASE_URL, "参数编码失败");
        }
    }

    /** 路径段编码（团队名等可能包含中文，需整体编码） */
    private static String encodePath(String value) throws ApiException {
        return encode(value == null ? "" : value);
    }

    private static String readAll(InputStream input) throws IOException {
        if (input == null) {
            return "";
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        try {
            while ((read = input.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
        } finally {
            closeQuietly(input);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
                // 忽略关闭异常
            }
        }
    }

    private static String defaultMessage(int code, int status) {
        switch (code) {
            case 1001:
                return "用户名或密码错误";
            case 1002:
                return "账号已停用";
            case 1003:
                return "尝试次数过多，请稍后再试";
            case 1004:
                return "未登录或登录已过期，请重新登录";
            case 1005:
                return "无权限执行该操作";
            case 2001:
                return "账号不存在";
            case 2002:
                return "参数错误";
            case 2003:
                return "记录不存在";
            case 9000:
                return "服务器内部错误";
            default:
                if (status == 401) {
                    return "未登录或登录已过期，请重新登录";
                }
                if (status == 403) {
                    return "无权限执行该操作";
                }
                return "请求失败（code=" + code + "）";
        }
    }
}
