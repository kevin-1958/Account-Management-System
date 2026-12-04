package com.tanbo.account.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.tabs.TabLayout;
import com.tanbo.account.R;
import com.tanbo.account.model.LogEntry;
import com.tanbo.account.model.Page;
import com.tanbo.account.net.ApiException;
import com.tanbo.account.ui.adapter.LogAdapter;
import com.tanbo.account.util.Async;
import com.tanbo.account.util.UiUtil;

/** 操作记录 / 新增账号记录：两个 Tab，分页加载，支持关键字搜索 */
public class LogsActivity extends BaseActivity {

    public static final int TAB_ALL = 0;
    public static final int TAB_CREATE = 1;
    public static final String EXTRA_TAB = "extra_tab";

    private static final int PAGE_SIZE = 30;

    private TabLayout tabs;
    private RecyclerView rvLogs;
    private SwipeRefreshLayout swipeLogs;
    private TextView tvLogsEmpty;
    private TextView tvLogsFooter;
    private EditText etKeyword;
    private LogAdapter adapter;

    private String type = "all";
    private String keyword = "";
    private int page = 1;
    private int total;
    private boolean hasMore;
    private boolean loading;
    private int requestSeq;

    /** 供其他页面打开记录页 */
    public static void start(Context context, int tab) {
        Intent intent = new Intent(context, LogsActivity.class);
        intent.putExtra(EXTRA_TAB, tab);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!ensureLoggedIn()) {
            return;
        }
        setContentView(R.layout.activity_logs);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setupToolbar(toolbar, getString(R.string.logs_title));

        tabs = findViewById(R.id.tabs);
        rvLogs = findViewById(R.id.rv_logs);
        swipeLogs = findViewById(R.id.swipe_logs);
        tvLogsEmpty = findViewById(R.id.tv_logs_empty);
        tvLogsFooter = findViewById(R.id.tv_logs_footer);
        etKeyword = findViewById(R.id.et_log_keyword);

        int initialTab = getIntent().getIntExtra(EXTRA_TAB, TAB_ALL);
        type = initialTab == TAB_CREATE ? "create" : "all";

        tabs.addTab(tabs.newTab().setText(R.string.logs_tab_all));
        tabs.addTab(tabs.newTab().setText(R.string.logs_tab_create));
        if (tabs.getTabAt(initialTab) != null) {
            tabs.getTabAt(initialTab).select();
        }
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                String newType = tab.getPosition() == TAB_CREATE ? "create" : "all";
                if (!newType.equals(type)) {
                    type = newType;
                    reload(false);
                }
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
                // 不处理
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
                reload(true);
            }
        });

        adapter = new LogAdapter();
        rvLogs.setLayoutManager(new LinearLayoutManager(this));
        rvLogs.setAdapter(adapter);
        rvLogs.addOnScrollListener(new RecyclerView.OnScrollListener() {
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

        swipeLogs.setColorSchemeColors(getColor(R.color.primary));
        swipeLogs.setOnRefreshListener(() -> reload(true));
        findViewById(R.id.btn_log_search).setOnClickListener(v -> applyKeyword());
        etKeyword.setOnEditorActionListener((v, actionId, event) -> {
            applyKeyword();
            return true;
        });

        reload(false);
    }

    private void applyKeyword() {
        keyword = etKeyword.getText().toString().trim();
        UiUtil.hideKeyboard(this, etKeyword);
        reload(true);
    }

    private void reload(boolean fromUser) {
        final int seq = ++requestSeq;
        loading = true;
        tvLogsEmpty.setVisibility(View.GONE);
        tvLogsFooter.setText(R.string.loading);
        tvLogsFooter.setVisibility(View.VISIBLE);
        Async.run(this, () -> api.listLogs(type, keyword, 1, PAGE_SIZE),
                new Async.Callback<Page<LogEntry>>() {
                    @Override
                    public void onSuccess(Page<LogEntry> data) {
                        if (seq != requestSeq) {
                            return;
                        }
                        loading = false;
                        swipeLogs.setRefreshing(false);
                        page = 1;
                        total = data.total;
                        adapter.setItems(data.list);
                        hasMore = adapter.getItems().size() < total;
                        updateState();
                    }

                    @Override
                    public void onError(ApiException e) {
                        if (seq != requestSeq) {
                            return;
                        }
                        loading = false;
                        swipeLogs.setRefreshing(false);
                        if (handleAuthError(e)) {
                            return;
                        }
                        UiUtil.toast(LogsActivity.this, e.getMessage());
                        tvLogsFooter.setText(R.string.load_more_error);
                        tvLogsFooter.setVisibility(View.VISIBLE);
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
        tvLogsFooter.setText(R.string.loading);
        tvLogsFooter.setVisibility(View.VISIBLE);
        Async.run(this, () -> api.listLogs(type, keyword, nextPage, PAGE_SIZE),
                new Async.Callback<Page<LogEntry>>() {
                    @Override
                    public void onSuccess(Page<LogEntry> data) {
                        if (seq != requestSeq) {
                            return;
                        }
                        loading = false;
                        page = nextPage;
                        total = data.total;
                        adapter.appendItems(data.list);
                        hasMore = adapter.getItems().size() < total;
                        updateState();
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
                        UiUtil.toast(LogsActivity.this, e.getMessage());
                        tvLogsFooter.setText(R.string.load_more_error);
                        tvLogsFooter.setVisibility(View.VISIBLE);
                    }
                });
    }

    private void updateState() {
        updateEmpty();
        if (hasMore || adapter.getItems().isEmpty()) {
            tvLogsFooter.setVisibility(View.GONE);
        } else {
            tvLogsFooter.setText(R.string.load_done);
            tvLogsFooter.setVisibility(View.VISIBLE);
        }
    }

    private void updateEmpty() {
        tvLogsEmpty.setVisibility(adapter.getItems().isEmpty() ? View.VISIBLE : View.GONE);
    }
}
