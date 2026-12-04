package com.tanbo.account.ui;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.tanbo.account.R;
import com.tanbo.account.model.Account;
import com.tanbo.account.model.Meta;
import com.tanbo.account.model.Page;
import com.tanbo.account.model.StatusDef;
import com.tanbo.account.model.Team;
import com.tanbo.account.model.Todo;
import com.tanbo.account.net.ApiClient;
import com.tanbo.account.net.ApiException;
import com.tanbo.account.ui.adapter.AccountAdapter;
import com.tanbo.account.ui.adapter.TeamAdapter;
import com.tanbo.account.ui.adapter.TodoSettingsAdapter;
import com.tanbo.account.util.Async;
import com.tanbo.account.util.UiUtil;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 主页面：关键字搜索、状态/团队筛选、分页列表、下拉刷新、长按多选、FAB 新增。
 * 点击账号弹出只读「账号详情」，可编辑账号或改状态。
 * 排序完全使用服务端默认顺序（sort=default），客户端不做重排。
 */
public class MainActivity extends BaseActivity {

    private static final int PAGE_SIZE = 20;
    private static final int REQ_EDIT = 1001;
    private static final int REQ_HANDOVER = 1002;

    private RecyclerView rvAccounts;
    private SwipeRefreshLayout swipe;
    private TextView tvTotal;
    private TextView tvEmpty;
    private TextView tvFooter;
    private TextView tvSelected;
    private EditText etKeyword;
    private Spinner spStatus;
    private Spinner spTeam;
    private FloatingActionButton fabAdd;
    private View layoutSelection;

    // 账号交接待办栏
    private LinearLayout todoList;
    private HorizontalScrollView todoScroll;
    private TextView tvTodoCount;
    private TextView tvTodoEmpty;
    private Dialog todoSettingsDialog;
    private TextView todoSettingsEmpty;
    private final List<Todo> todos = new ArrayList<>();
    private int todoRequestSeq;
    private boolean todoUpdating;

    private AccountAdapter adapter;

    private Meta meta;
    private final List<String> statusKeys = new ArrayList<>();
    private final List<String> statusLabels = new ArrayList<>();
    private final List<String> teamValues = new ArrayList<>();
    private final List<String> teamLabels = new ArrayList<>();

    private String keyword = "";
    private String statusFilter = "";
    private String teamFilter = "";
    private int page = 1;
    private int total;
    private boolean hasMore;
    private boolean loading;
    private boolean suppressFilterCallback;
    private int requestSeq;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!ensureLoggedIn()) {
            return;
        }
        setContentView(R.layout.activity_main);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setupToolbar(toolbar, getString(R.string.app_name));
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(false);
        }

        rvAccounts = findViewById(R.id.rv_accounts);
        swipe = findViewById(R.id.swipe);
        tvTotal = findViewById(R.id.tv_total);
        tvEmpty = findViewById(R.id.tv_empty);
        tvFooter = findViewById(R.id.tv_footer);
        tvSelected = findViewById(R.id.tv_selected);
        etKeyword = findViewById(R.id.et_keyword);
        spStatus = findViewById(R.id.sp_status);
        spTeam = findViewById(R.id.sp_team);
        fabAdd = findViewById(R.id.fab_add);
        layoutSelection = findViewById(R.id.layout_selection);

        // 账号交接待办栏
        todoList = findViewById(R.id.todo_list);
        todoScroll = findViewById(R.id.sv_todo);
        tvTodoCount = findViewById(R.id.tv_todo_count);
        tvTodoEmpty = findViewById(R.id.tv_todo_empty);
        findViewById(R.id.btn_todo_add).setOnClickListener(v -> showTodoCreateDialog());
        findViewById(R.id.btn_todo_settings).setOnClickListener(v -> showTodoSettingsDialog(null));

        adapter = new AccountAdapter(new AccountAdapter.Listener() {
            @Override
            public void onItemClick(Account account) {
                if (account != null && !account.id.isEmpty()) {
                    showAccountDetail(account);
                }
            }

            @Override
            public void onSelectionChanged(int selectedCount, boolean selectMode) {
                layoutSelection.setVisibility(selectMode ? View.VISIBLE : View.GONE);
                if (selectMode) {
                    tvSelected.setText(getString(R.string.selected_count, selectedCount));
                    fabAdd.hide();
                } else {
                    fabAdd.show();
                }
            }
        });

        rvAccounts.setLayoutManager(new LinearLayoutManager(this));
        rvAccounts.setAdapter(adapter);
        rvAccounts.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || loading || !hasMore) {
                    return;
                }
                LinearLayoutManager lm = (LinearLayoutManager) recyclerView.getLayoutManager();
                if (lm == null) {
                    return;
                }
                if (lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 3) {
                    loadMore();
                }
            }
        });

        swipe.setColorSchemeColors(getColor(R.color.primary));
        swipe.setOnRefreshListener(() -> reload(true));

        findViewById(R.id.btn_search).setOnClickListener(v -> applyKeyword());
        findViewById(R.id.btn_reset).setOnClickListener(v -> resetFilters());
        etKeyword.setOnEditorActionListener((v, actionId, event) -> {
            applyKeyword();
            return true;
        });
        fabAdd.setOnClickListener(v -> openEditor(null));
        findViewById(R.id.btn_handover).setOnClickListener(v -> {
            List<String> ids = adapter.getSelectedIds();
            if (ids.isEmpty()) {
                UiUtil.toast(this, getString(R.string.handover_no_selection));
                return;
            }
            startHandover(ids);
        });
        findViewById(R.id.btn_cancel_select).setOnClickListener(v -> adapter.exitSelectMode());

        spStatus.setOnItemSelectedListener(new SimpleItemSelectedListener() {
            @Override
            public void onItemSelected(int position) {
                if (suppressFilterCallback) {
                    return;
                }
                String value = position >= 0 && position < statusKeys.size()
                        ? statusKeys.get(position) : "";
                if (!value.equals(statusFilter)) {
                    statusFilter = value;
                    reload(true);
                }
            }
        });
        spTeam.setOnItemSelectedListener(new SimpleItemSelectedListener() {
            @Override
            public void onItemSelected(int position) {
                if (suppressFilterCallback) {
                    return;
                }
                String value = position >= 0 && position < teamValues.size()
                        ? teamValues.get(position) : "";
                if (!value.equals(teamFilter)) {
                    teamFilter = value;
                    reload(true);
                }
            }
        });

        loadMeta();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 待办栏每次回到主页面都重新拉取（也覆盖首次进入 onCreate → onResume）
        if (session != null && session.isLoggedIn() && todoList != null) {
            loadTodos();
        }
    }

    // ------------------------------------------------------------------
    // 元数据与筛选项
    // ------------------------------------------------------------------

    private void loadMeta() {
        showLoading();
        Async.run(this, () -> api.meta(true), new Async.Callback<Meta>() {
            @Override
            public void onSuccess(Meta data) {
                hideLoading();
                meta = data;
                adapter.setMeta(data);
                buildFilters();
                reload(false);
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                if (!handleAuthError(e)) {
                    UiUtil.toast(MainActivity.this, e.getMessage());
                    buildFilters();
                    reload(false);
                }
            }
        });
    }

    /** 构建状态 / 团队下拉项，并尽量保留当前筛选值 */
    private void buildFilters() {
        statusKeys.clear();
        statusLabels.clear();
        statusKeys.add("");
        statusLabels.add(getString(R.string.status_all));
        teamValues.clear();
        teamLabels.clear();
        teamValues.add("");
        teamLabels.add(getString(R.string.team_all));
        teamValues.add("__none__");
        teamLabels.add(getString(R.string.team_none));

        if (meta != null) {
            for (StatusDef status : meta.statuses) {
                statusKeys.add(status.key);
                statusLabels.add(status.label);
            }
            for (String team : meta.teams) {
                if (!team.isEmpty()) {
                    teamValues.add(team);
                    teamLabels.add(team);
                }
            }
        }

        suppressFilterCallback = true;
        ArrayAdapter<String> statusAdapter = new ArrayAdapter<>(
                this, R.layout.spinner_item, statusLabels);
        statusAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spStatus.setAdapter(statusAdapter);
        int statusIndex = statusKeys.indexOf(statusFilter);
        spStatus.setSelection(statusIndex >= 0 ? statusIndex : 0);

        ArrayAdapter<String> teamAdapter = new ArrayAdapter<>(
                this, R.layout.spinner_item, teamLabels);
        teamAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spTeam.setAdapter(teamAdapter);
        int teamIndex = teamValues.indexOf(teamFilter);
        spTeam.setSelection(teamIndex >= 0 ? teamIndex : 0);
        suppressFilterCallback = false;
    }

    private void applyKeyword() {
        keyword = etKeyword.getText().toString().trim();
        UiUtil.hideKeyboard(this, etKeyword);
        reload(true);
    }

    private void resetFilters() {
        etKeyword.setText("");
        keyword = "";
        statusFilter = "";
        teamFilter = "";
        buildFilters();
        reload(true);
    }

    // ------------------------------------------------------------------
    // 列表加载
    // ------------------------------------------------------------------

    private void reload(boolean fromUser) {
        final int seq = ++requestSeq;
        loading = true;
        tvEmpty.setVisibility(View.GONE);
        tvFooter.setText(R.string.loading);
        tvFooter.setVisibility(View.VISIBLE);
        Async.run(this, () -> api.listAccounts(keyword, statusFilter, teamFilter, 1, PAGE_SIZE),
                new Async.Callback<Page<Account>>() {
                    @Override
                    public void onSuccess(Page<Account> data) {
                        if (seq != requestSeq) {
                            return;
                        }
                        loading = false;
                        swipe.setRefreshing(false);
                        page = 1;
                        total = data.total;
                        adapter.setItems(data.list);
                        hasMore = adapter.getItems().size() < total;
                        updateListState();
                    }

                    @Override
                    public void onError(ApiException e) {
                        if (seq != requestSeq) {
                            return;
                        }
                        loading = false;
                        swipe.setRefreshing(false);
                        if (handleAuthError(e)) {
                            return;
                        }
                        UiUtil.toast(MainActivity.this, e.getMessage());
                        tvFooter.setText(R.string.load_more_error);
                        tvFooter.setVisibility(View.VISIBLE);
                        updateEmpty();
                    }
                });
    }

    private void loadMore() {
        if (loading || !hasMore) {
            return;
        }
        final int nextPage = page + 1;
        final int seq = ++requestSeq;
        loading = true;
        tvFooter.setText(R.string.loading);
        tvFooter.setVisibility(View.VISIBLE);
        Async.run(this, () -> api.listAccounts(keyword, statusFilter, teamFilter,
                        nextPage, PAGE_SIZE), new Async.Callback<Page<Account>>() {
                    @Override
                    public void onSuccess(Page<Account> data) {
                        if (seq != requestSeq) {
                            return;
                        }
                        loading = false;
                        page = nextPage;
                        total = data.total;
                        adapter.appendItems(data.list);
                        hasMore = adapter.getItems().size() < total;
                        updateListState();
                    }

                    @Override
                    public void onError(ApiException e) {
                        if (seq != requestSeq) {
                            return;
                        }
                        loading = false;
                        if (handleAuthError(e)) {
                            return;
                        }
                        UiUtil.toast(MainActivity.this, e.getMessage());
                        tvFooter.setText(R.string.load_more_error);
                        tvFooter.setVisibility(View.VISIBLE);
                    }
                });
    }

    private void updateListState() {
        int loaded = adapter.getItems().size();
        tvTotal.setText(getString(R.string.total_loaded, total, loaded));
        updateEmpty();
        if (hasMore || loaded == 0) {
            tvFooter.setVisibility(View.GONE);
        } else {
            tvFooter.setText(R.string.load_done);
            tvFooter.setVisibility(View.VISIBLE);
        }
    }

    private void updateEmpty() {
        boolean empty = adapter.getItems().isEmpty();
        tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            boolean filtering = !keyword.isEmpty() || !statusFilter.isEmpty() || !teamFilter.isEmpty();
            tvEmpty.setText(filtering ? R.string.empty_search : R.string.empty_accounts);
        }
    }

    private void startHandover(List<String> ids) {
        Intent intent = new Intent(this, HandoverActivity.class);
        if (ids != null && !ids.isEmpty()) {
            intent.putStringArrayListExtra(HandoverActivity.EXTRA_IDS, new ArrayList<>(ids));
        }
        startActivityForResult(intent, REQ_HANDOVER);
    }

    /** 打开新增（id 为 null）或编辑账号页面 */
    private void openEditor(String id) {
        Intent intent = new Intent(this, AccountEditActivity.class);
        if (id != null && !id.isEmpty()) {
            intent.putExtra(AccountEditActivity.EXTRA_ID, id);
        }
        startActivityForResult(intent, REQ_EDIT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_EDIT || requestCode == REQ_HANDOVER) {
            if (adapter.isSelectMode()) {
                adapter.exitSelectMode();
            }
            if (resultCode == RESULT_OK) {
                reload(false);
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (adapter != null && adapter.isSelectMode()) {
            adapter.exitSelectMode();
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------------
    // 账号详情 / 改状态
    // ------------------------------------------------------------------

    /** 点击账号：弹出只读「账号详情」 */
    private void showAccountDetail(Account account) {
        AccountDetailDialog.show(this, account, meta, null,
                AccountDetailDialog.BTN_EDIT | AccountDetailDialog.BTN_STATUS,
                new AccountDetailDialog.Listener() {
                    @Override
                    public void onEdit(Account item) {
                        openEditor(item.id);
                    }

                    @Override
                    public void onStatusChange(Account item) {
                        showStatusPicker(item);
                    }

                    @Override
                    public void onDelete(Account item) {
                        // 主列表不提供直接删除，保持原有「编辑页删除」流程
                    }
                });
    }

    /** 改状态：列出全部状态，选中后按规则 PUT */
    private void showStatusPicker(Account account) {
        List<StatusDef> statuses = meta == null ? new ArrayList<>() : meta.statuses;
        if (statuses.isEmpty()) {
            UiUtil.toast(this, getString(R.string.load_more_error));
            return;
        }
        final String[] labels = new String[statuses.size()];
        int checked = -1;
        for (int i = 0; i < statuses.size(); i++) {
            labels[i] = statuses.get(i).label;
            if (statuses.get(i).key.equals(account.status)) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.status_change_pick)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which >= 0 && which < statuses.size()) {
                        changeStatus(account, statuses.get(which).key);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /**
     * 状态切换规则：
     * 1) 目标不是「新号 / 正在使用」→ 直接 PUT；
     * 2) 当前「新号」→「正在使用」→ 直接 PUT；
     * 3) 其他情况先确认抖音名 / 抖音号 / UID（抖音号与 UID 必填）再 PUT 完整账号。
     */
    private void changeStatus(Account account, String newStatus) {
        if (newStatus == null || newStatus.equals(account.status)) {
            return;
        }
        boolean needDouyin = "new".equals(newStatus) || "using".equals(newStatus);
        boolean fastPath = !needDouyin
                || ("new".equals(account.status) && "using".equals(newStatus));
        if (fastPath) {
            applyStatus(account, newStatus, null, null, null);
        } else {
            showDouyinConfirm(account, newStatus);
        }
    }

    private void showDouyinConfirm(Account account, String newStatus) {
        View content = getLayoutInflater().inflate(R.layout.dialog_douyin_confirm, null);
        final EditText etName = content.findViewById(R.id.et_confirm_douyin_name);
        final EditText etUid = content.findViewById(R.id.et_confirm_uid);
        final EditText etDouyinId = content.findViewById(R.id.et_confirm_douyin_id);
        etName.setText(account.douyinName);
        etUid.setText(account.uid);
        etDouyinId.setText(account.douyinId);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.douyin_confirm_title)
                .setView(content)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = etName.getText().toString().trim();
                    String uid = etUid.getText().toString().trim();
                    String douyinId = etDouyinId.getText().toString().trim();
                    if (TextUtils.isEmpty(uid)) {
                        UiUtil.toast(this, getString(R.string.douyin_uid_required));
                        etUid.requestFocus();
                        return;
                    }
                    if (TextUtils.isEmpty(douyinId)) {
                        UiUtil.toast(this, getString(R.string.douyin_id_required));
                        etDouyinId.requestFocus();
                        return;
                    }
                    UiUtil.hideKeyboard(this, etDouyinId);
                    dialog.dismiss();
                    applyStatus(account, newStatus, name, uid, douyinId);
                }));
        dialog.show();
    }

    /** PUT 完整账号（状态 + 可选的抖音名/UID/抖音号） */
    private void applyStatus(Account source, String newStatus,
                             String douyinName, String uid, String douyinId) {
        final Account target = source.copy();
        target.status = newStatus;
        if (douyinName != null) {
            target.douyinName = douyinName;
        }
        if (uid != null) {
            target.uid = uid;
        }
        if (douyinId != null) {
            target.douyinId = douyinId;
        }
        showLoading();
        Async.run(this, () -> api.updateAccount(target), new Async.Callback<Account>() {
            @Override
            public void onSuccess(Account data) {
                hideLoading();
                UiUtil.toast(MainActivity.this, getString(R.string.status_changed));
                reload(false);
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                if (!handleAuthError(e)) {
                    UiUtil.toast(MainActivity.this, e.getMessage());
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // 账号交接待办栏
    // ------------------------------------------------------------------

    /** 拉取待办列表并刷新待办栏（进入页面、新增 / 改状态 / 删除后都调用） */
    private void loadTodos() {
        final int seq = ++todoRequestSeq;
        Async.run(this, () -> api.listTodos(), new Async.Callback<List<Todo>>() {
            @Override
            public void onSuccess(List<Todo> data) {
                if (seq != todoRequestSeq) {
                    return;
                }
                todos.clear();
                if (data != null) {
                    todos.addAll(data);
                }
                renderTodos();
            }

            @Override
            public void onError(ApiException e) {
                if (seq != todoRequestSeq) {
                    return;
                }
                // 待办栏是辅助信息：普通网络错误静默处理，登录过期仍统一跳登录页
                handleAuthError(e);
            }
        });
    }

    /** 渲染数量徽标 + 横向滚动卡片（空列表显示「没有待办」） */
    private void renderTodos() {
        if (todoList == null) {
            return;
        }
        int pending = 0;
        for (Todo todo : todos) {
            if (!todo.isDone()) {
                pending++;
            }
        }
        if (pending > 0) {
            tvTodoCount.setText(getString(R.string.todo_count_pending, pending));
            tvTodoCount.setBackgroundResource(R.drawable.bg_todo_count);
            tvTodoCount.setTextColor(getColor(R.color.warning));
        } else {
            tvTodoCount.setText(R.string.todo_count_none);
            tvTodoCount.setBackgroundResource(R.drawable.bg_todo_count_none);
            tvTodoCount.setTextColor(getColor(R.color.text_hint));
        }

        todoList.removeAllViews();
        boolean empty = todos.isEmpty();
        todoScroll.setVisibility(empty ? View.GONE : View.VISIBLE);
        tvTodoEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            return;
        }
        LayoutInflater inflater = getLayoutInflater();
        for (Todo todo : todos) {
            View item = inflater.inflate(R.layout.item_todo_strip, todoList, false);
            bindTodoItem(item, todo);
            todoList.addView(item);
        }
    }

    /** 绑定一张待办卡片：团队、状态标签、需要 N 个号 · 日期、备注 */
    private void bindTodoItem(View item, final Todo todo) {
        TextView teamView = item.findViewById(R.id.tv_todo_team);
        TextView statusView = item.findViewById(R.id.tv_todo_status);
        TextView metaView = item.findViewById(R.id.tv_todo_meta);
        TextView noteView = item.findViewById(R.id.tv_todo_note);

        boolean done = todo.isDone();
        String team = todo.team == null || todo.team.isEmpty()
                ? getString(R.string.label_no_team) : todo.team;
        teamView.setText(team);
        statusView.setText(done ? R.string.todo_status_done : R.string.todo_status_pending);
        statusView.setBackgroundResource(
                done ? R.drawable.bg_badge_done : R.drawable.bg_badge_pending);
        statusView.setTextColor(getColor(done ? R.color.accent : R.color.warning));
        metaView.setText(getString(R.string.todo_need_count, todo.count, todo.needDate));
        if (todo.note == null || todo.note.isEmpty()) {
            noteView.setVisibility(View.GONE);
        } else {
            noteView.setVisibility(View.VISIBLE);
            noteView.setText(todo.note);
        }
        item.setAlpha(done ? 0.65f : 1f);
        // 点卡片直接打开待办栏设置，并定位到该条
        item.setOnClickListener(v -> showTodoSettingsDialog(todo.id));
    }

    /** 「账号交接」：选择团队 + 数量 + 日期 + 备注，POST /api/todos */
    private void showTodoCreateDialog() {
        View content = getLayoutInflater().inflate(R.layout.dialog_todo_create, null);
        final Spinner spTeam = content.findViewById(R.id.sp_todo_team);
        final EditText etCount = content.findViewById(R.id.et_todo_count);
        final EditText etNote = content.findViewById(R.id.et_todo_note);
        final TextView tvDate = content.findViewById(R.id.tv_todo_date);
        final TextView tvNoTeams = content.findViewById(R.id.tv_todo_no_teams);

        final List<String> teams = new ArrayList<>();
        if (meta != null && meta.teams != null) {
            for (String team : meta.teams) {
                if (team != null && !team.isEmpty()) {
                    teams.add(team);
                }
            }
        }
        final boolean hasTeams = !teams.isEmpty();
        ArrayAdapter<String> teamAdapter = new ArrayAdapter<>(this, R.layout.spinner_item,
                hasTeams ? teams : Collections.singletonList(getString(R.string.todo_no_teams)));
        teamAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spTeam.setAdapter(teamAdapter);
        spTeam.setEnabled(hasTeams);
        // 没有团队时给出提示并禁用提交
        tvNoTeams.setVisibility(hasTeams ? View.GONE : View.VISIBLE);

        etCount.setText("1");
        etCount.setSelection(etCount.getText().length());

        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.DAY_OF_MONTH, 1);
        final String[] needDate = {formatTodoDate(calendar.getTime())};
        tvDate.setText(needDate[0]);
        tvDate.setOnClickListener(v -> showTodoDatePicker(needDate, tvDate));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.todo_create_title)
                .setView(content)
                .setPositiveButton(R.string.todo_add_submit, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            positive.setEnabled(hasTeams);
            positive.setOnClickListener(v -> {
                if (!hasTeams) {
                    UiUtil.toast(this, getString(R.string.todo_no_teams));
                    return;
                }
                int position = spTeam.getSelectedItemPosition();
                if (position < 0 || position >= teams.size()) {
                    UiUtil.toast(this, getString(R.string.todo_team_required));
                    return;
                }
                int count;
                try {
                    count = Integer.parseInt(etCount.getText().toString().trim());
                } catch (NumberFormatException e) {
                    count = 0;
                }
                if (count < 1 || count > 999) {
                    UiUtil.toast(this, getString(R.string.todo_count_invalid));
                    etCount.requestFocus();
                    return;
                }
                if (needDate[0] == null || needDate[0].isEmpty()) {
                    UiUtil.toast(this, getString(R.string.todo_date_required));
                    return;
                }
                String note = etNote.getText().toString().trim();
                UiUtil.hideKeyboard(this, etNote);
                submitTodo(dialog, teams.get(position), count, needDate[0], note);
            });
        });
        dialog.show();
    }

    /** 日期选择：默认明天，格式 yyyy-MM-dd */
    private void showTodoDatePicker(final String[] needDate, final TextView target) {
        Calendar calendar = Calendar.getInstance();
        try {
            Date parsed = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).parse(needDate[0]);
            if (parsed != null) {
                calendar.setTime(parsed);
            }
        } catch (Exception ignored) {
            // 解析失败就用今天
        }
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
            Calendar picked = Calendar.getInstance();
            picked.set(year, month, dayOfMonth);
            needDate[0] = formatTodoDate(picked.getTime());
            target.setText(needDate[0]);
        }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH));
        picker.show();
    }

    private static String formatTodoDate(Date date) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(date);
    }

    private void submitTodo(final AlertDialog dialog, String team, int count,
                            String needDate, String note) {
        showLoading();
        Async.run(this, () -> api.createTodo(team, count, needDate, note),
                new Async.Callback<Todo>() {
                    @Override
                    public void onSuccess(Todo data) {
                        hideLoading();
                        UiUtil.toast(MainActivity.this, getString(R.string.todo_created));
                        if (dialog.isShowing()) {
                            dialog.dismiss();
                        }
                        loadTodos();
                    }

                    @Override
                    public void onError(ApiException e) {
                        hideLoading();
                        showError(e);
                    }
                });
    }

    /** 待办栏设置：列出全部待办，勾选完成 / 取消恢复，删除需二次确认，关闭时刷新待办栏 */
    private void showTodoSettingsDialog(String focusId) {
        if (todoSettingsDialog != null && todoSettingsDialog.isShowing()) {
            return;
        }
        final Dialog dialog = new Dialog(this);
        todoSettingsDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (todoSettingsDialog == d) {
                todoSettingsDialog = null;
                todoSettingsEmpty = null;
            }
            loadTodos();
        });
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_todo_settings);

        final ListView listView = dialog.findViewById(R.id.lv_todos);
        final TextView emptyView = dialog.findViewById(R.id.tv_todo_settings_empty);
        todoSettingsEmpty = emptyView;

        TodoSettingsAdapter settingsAdapter = new TodoSettingsAdapter(this,
                new TodoSettingsAdapter.Listener() {
                    @Override
                    public void onToggle(Todo todo, boolean done) {
                        applyTodoStatus(todo, done ? Todo.STATUS_DONE : Todo.STATUS_PENDING);
                    }

                    @Override
                    public void onDelete(Todo todo) {
                        confirmDeleteTodo(todo);
                    }
                });
        listView.setAdapter(settingsAdapter);
        settingsAdapter.setItems(todos);
        emptyView.setVisibility(todos.isEmpty() ? View.VISIBLE : View.GONE);

        // 弹窗高度按待办条数自适应（最多 5 行）
        int rows = Math.max(1, Math.min(todos.size(), 5));
        int rowHeight = (int) (68 * getResources().getDisplayMetrics().density);
        listView.getLayoutParams().height = rows * rowHeight;
        listView.requestLayout();

        dialog.findViewById(R.id.btn_todo_new).setOnClickListener(v -> {
            dialog.dismiss();
            showTodoCreateDialog();
        });
        dialog.findViewById(R.id.btn_todo_settings_close)
                .setOnClickListener(v -> dialog.dismiss());

        int index = settingsAdapter.indexOf(focusId);
        if (index >= 0) {
            listView.setSelection(index);
        }

        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    /** PUT /api/todos/{id}：勾选 → done，取消勾选 → pending */
    private void applyTodoStatus(final Todo todo, final String status) {
        if (todo == null || TextUtils.isEmpty(todo.id) || status.equals(todo.status)) {
            return;
        }
        if (todoUpdating) {
            // 上一次请求未结束：忽略本次切换，列表按当前数据重新绑定
            notifyTodoSettingsChanged();
            return;
        }
        todoUpdating = true;
        showLoading();
        Async.run(this, () -> api.updateTodoStatus(todo.id, status),
                new Async.Callback<Todo>() {
                    @Override
                    public void onSuccess(Todo data) {
                        todoUpdating = false;
                        hideLoading();
                        todo.status = status;
                        todo.completedAt = "";
                        todo.completedBy = "";
                        if (data != null && !TextUtils.isEmpty(data.id)) {
                            todo.status = data.status;
                            todo.completedAt = data.completedAt;
                            todo.completedBy = data.completedBy;
                        }
                        notifyTodoSettingsChanged();
                        UiUtil.toast(MainActivity.this, getString(todo.isDone()
                                ? R.string.todo_mark_done : R.string.todo_mark_pending));
                        loadTodos();
                    }

                    @Override
                    public void onError(ApiException e) {
                        todoUpdating = false;
                        hideLoading();
                        // 失败时按原状态重新绑定，勾选框回滚
                        notifyTodoSettingsChanged();
                        showError(e);
                    }
                });
    }

    private void notifyTodoSettingsChanged() {
        if (todoSettingsDialog == null || !todoSettingsDialog.isShowing()) {
            return;
        }
        ListView listView = todoSettingsDialog.findViewById(R.id.lv_todos);
        if (listView != null && listView.getAdapter() instanceof TodoSettingsAdapter) {
            ((TodoSettingsAdapter) listView.getAdapter()).notifyDataSetChanged();
        }
    }

    private void confirmDeleteTodo(final Todo todo) {
        if (todo == null) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.todo_delete_confirm_title)
                .setMessage(R.string.todo_delete_confirm_message)
                .setPositiveButton(R.string.delete, (d, which) -> deleteTodo(todo))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** DELETE /api/todos/{id} */
    private void deleteTodo(final Todo todo) {
        if (todo == null || TextUtils.isEmpty(todo.id)) {
            return;
        }
        showLoading();
        Async.run(this, () -> {
            api.deleteTodo(todo.id);
            return Boolean.TRUE;
        }, new Async.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean data) {
                hideLoading();
                todos.remove(todo);
                if (todoSettingsDialog != null && todoSettingsDialog.isShowing()) {
                    ListView listView = todoSettingsDialog.findViewById(R.id.lv_todos);
                    if (listView != null
                            && listView.getAdapter() instanceof TodoSettingsAdapter) {
                        ((TodoSettingsAdapter) listView.getAdapter()).remove(todo);
                    }
                    if (todoSettingsEmpty != null) {
                        todoSettingsEmpty.setVisibility(
                                todos.isEmpty() ? View.VISIBLE : View.GONE);
                    }
                }
                UiUtil.toast(MainActivity.this, getString(R.string.todo_deleted));
                loadTodos();
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                showError(e);
            }
        });
    }

    // ------------------------------------------------------------------
    // 菜单
    // ------------------------------------------------------------------

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_handover) {
            if (adapter.getSelectedCount() > 0) {
                startHandover(adapter.getSelectedIds());
            } else {
                startHandover(null);
            }
            return true;
        }
        if (id == R.id.action_create_logs) {
            LogsActivity.start(this, LogsActivity.TAB_CREATE);
            return true;
        }
        if (id == R.id.action_logs) {
            LogsActivity.start(this, LogsActivity.TAB_ALL);
            return true;
        }
        if (id == R.id.action_records) {
            RecordsActivity.start(this, RecordsActivity.TAB_REG);
            return true;
        }
        if (id == R.id.action_teams) {
            loadTeamsAndShow();
            return true;
        }
        if (id == R.id.action_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        if (id == R.id.action_logout) {
            confirmLogout();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ------------------------------------------------------------------
    // 团队管理
    // ------------------------------------------------------------------

    /** 拉取 meta + 团队（含主持），然后打开团队管理弹窗 */
    private void loadTeamsAndShow() {
        showLoading();
        Async.run(this, () -> {
            TeamSnapshot snapshot = new TeamSnapshot();
            snapshot.meta = api.meta(true);
            snapshot.teams = api.listTeamsFull();
            return snapshot;
        }, new Async.Callback<TeamSnapshot>() {
            @Override
            public void onSuccess(TeamSnapshot data) {
                hideLoading();
                applyTeams(data.meta, data.teams);
                showTeamManagerDialog(data.teams);
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                showError(e);
            }
        });
    }

    /** 团队变更后同步本地 meta 与筛选项 */
    private void applyTeams(Meta newMeta, List<Team> teams) {
        if (newMeta != null) {
            meta = newMeta;
        } else if (meta == null) {
            meta = new Meta();
        }
        if (meta != null) {
            List<String> names = new ArrayList<>();
            if (teams != null) {
                for (Team team : teams) {
                    if (team != null && team.name != null && !team.name.isEmpty()) {
                        names.add(team.name);
                    }
                }
            }
            meta.teams = names;
        }
        String previousTeam = teamFilter;
        adapter.setMeta(meta);
        buildFilters();
        if (!previousTeam.isEmpty() && teamValues.indexOf(previousTeam) < 0) {
            // 当前筛选的团队已被删除 / 改名，回到「全部团队」并刷新列表
            teamFilter = "";
            suppressFilterCallback = true;
            spTeam.setSelection(0);
            suppressFilterCallback = false;
            reload(false);
        }
    }

    private void showTeamManagerDialog(List<Team> teams) {
        Dialog dialog = new Dialog(this);
        teamDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (teamDialog == d) {
                teamDialog = null;
            }
        });
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_team_manage);

        ListView listView = dialog.findViewById(R.id.lv_teams);
        View emptyView = dialog.findViewById(R.id.tv_teams_empty);
        final TeamAdapter teamAdapter = new TeamAdapter(team -> showTeamFormDialog(dialog, team));
        listView.setAdapter(teamAdapter);
        teamAdapter.setItems(teams);
        int count = teamAdapter.getCount();
        emptyView.setVisibility(count == 0 ? View.VISIBLE : View.GONE);
        // 弹窗高度按团队条数自适应（最多 6 行）
        int rows = Math.max(1, Math.min(count, 6));
        int rowHeight = (int) (56 * getResources().getDisplayMetrics().density);
        listView.getLayoutParams().height = rows * rowHeight;
        listView.requestLayout();

        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            Team team = teamAdapter.getItem(position);
            if (team == null) {
                return true;
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.teams_title)
                    .setMessage(getString(R.string.team_delete_confirm, team.name))
                    .setPositiveButton(R.string.confirm,
                            (d, which) -> deleteTeam(dialog, team.name))
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return true;
        });

        Button addButton = dialog.findViewById(R.id.btn_team_add);
        addButton.setOnClickListener(v -> showTeamFormDialog(dialog, null));
        Button closeButton = dialog.findViewById(R.id.btn_team_close);
        closeButton.setOnClickListener(v -> dialog.dismiss());

        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    /** 新建（team 为 null）或修改团队：团队名 + 主持名都必填 */
    private void showTeamFormDialog(Dialog parent, Team team) {
        final boolean isNew = team == null;
        View content = getLayoutInflater().inflate(R.layout.dialog_team_edit, null);
        final EditText etName = content.findViewById(R.id.et_team_name);
        final EditText etLeader = content.findViewById(R.id.et_team_leader);
        if (!isNew) {
            etName.setText(team.name);
            etLeader.setText(team.leader);
        }

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isNew ? R.string.team_create_title : R.string.team_edit_title)
                .setView(content)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = etName.getText().toString().trim();
                    String leader = etLeader.getText().toString().trim();
                    if (TextUtils.isEmpty(name)) {
                        UiUtil.toast(this, getString(R.string.team_name_required));
                        etName.requestFocus();
                        return;
                    }
                    if (TextUtils.isEmpty(leader)) {
                        UiUtil.toast(this, getString(R.string.team_leader_required));
                        etLeader.requestFocus();
                        return;
                    }
                    UiUtil.hideKeyboard(this, etLeader);
                    dialog.dismiss();
                    if (isNew) {
                        createTeam(name, leader);
                    } else {
                        updateTeam(team.name, name, leader);
                    }
                }));
        dialog.show();
    }

    private void createTeam(String name, String leader) {
        showLoading();
        Async.run(this, () -> api.createTeam(name, leader), new Async.Callback<List<String>>() {
            @Override
            public void onSuccess(List<String> data) {
                hideLoading();
                UiUtil.toast(MainActivity.this, getString(R.string.team_added, name));
                refreshTeams();
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                showError(e);
            }
        });
    }

    private void updateTeam(String oldName, String name, String leader) {
        showLoading();
        Async.run(this, () -> api.updateTeam(oldName, name, leader),
                new Async.Callback<List<Team>>() {
                    @Override
                    public void onSuccess(List<Team> data) {
                        hideLoading();
                        UiUtil.toast(MainActivity.this, getString(R.string.team_updated, name));
                        refreshTeams();
                        // 服务端已同步该团队下账号的 team/host，刷新主列表
                        reload(false);
                    }

                    @Override
                    public void onError(ApiException e) {
                        hideLoading();
                        showError(e);
                    }
                });
    }

    private void deleteTeam(Dialog parent, String name) {
        showLoading();
        Async.run(this, () -> api.deleteTeam(name), new Async.Callback<List<String>>() {
            @Override
            public void onSuccess(List<String> teams) {
                hideLoading();
                if (parent != null && parent.isShowing()) {
                    parent.dismiss();
                }
                UiUtil.toast(MainActivity.this, getString(R.string.team_deleted, name));
                refreshTeams();
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                showError(e);
            }
        });
    }

    /** 团队有变更：关闭旧弹窗后重新拉取并打开团队弹窗 */
    private void refreshTeams() {
        if (teamDialog != null && teamDialog.isShowing()) {
            teamDialog.dismiss();
        }
        teamDialog = null;
        loadTeamsAndShow();
    }

    private Dialog teamDialog;

    // ------------------------------------------------------------------
    // 退出登录
    // ------------------------------------------------------------------

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.menu_logout)
                .setMessage(R.string.logout_confirm_message)
                .setPositiveButton(R.string.confirm, (d, which) -> doLogout())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void doLogout() {
        showLoading();
        Async.run(this, () -> {
            api.logout();
            return Boolean.TRUE;
        }, new Async.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean data) {
                hideLoading();
                session.clearAuth();
                ApiClient.get(MainActivity.this).invalidateMeta();
                UiUtil.toast(MainActivity.this, getString(R.string.logout_done));
                gotoLogin();
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                // 即使服务端退出失败，本地也清除登录态
                session.clearAuth();
                ApiClient.get(MainActivity.this).invalidateMeta();
                UiUtil.toast(MainActivity.this, getString(R.string.logout_done));
                gotoLogin();
            }
        });
    }

    /** meta 与团队列表的一次性快照 */
    private static class TeamSnapshot {
        Meta meta = new Meta();
        List<Team> teams = new ArrayList<>();
    }

    /** 简化 Spinner 监听 */
    private abstract static class SimpleItemSelectedListener implements
            android.widget.AdapterView.OnItemSelectedListener {
        abstract void onItemSelected(int position);

        @Override
        public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                   int position, long id) {
            onItemSelected(position);
        }

        @Override
        public void onNothingSelected(android.widget.AdapterView<?> parent) {
            // 不处理
        }
    }
}
