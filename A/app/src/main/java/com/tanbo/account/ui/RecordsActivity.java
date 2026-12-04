package com.tanbo.account.ui;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.tabs.TabLayout;
import com.tanbo.account.R;
import com.tanbo.account.model.AcctRecord;
import com.tanbo.account.model.Meta;
import com.tanbo.account.model.Page;
import com.tanbo.account.net.ApiException;
import com.tanbo.account.ui.adapter.RecordAdapter;
import com.tanbo.account.util.Async;
import com.tanbo.account.util.UiUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * 账号记录页：新增账号记录（/api/records/reg）与账号注销记录（/api/records/dereg），
 * 分页加载；点击记录查看只读详情，可编辑 / 删除该条记录快照，并可导出 xlsx 分享。
 */
public class RecordsActivity extends BaseActivity {

    public static final int TAB_REG = 0;
    public static final int TAB_DEREG = 1;
    public static final String EXTRA_TAB = "extra_tab";

    private static final int PAGE_SIZE = 30;
    private static final int REQ_EDIT_RECORD = 2001;

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private TabLayout tabs;
    private RecyclerView rvRecords;
    private SwipeRefreshLayout swipeRecords;
    private TextView tvTotal;
    private TextView tvEmpty;
    private TextView tvFooter;
    private RecordAdapter adapter;

    private Meta meta;
    private String kind = "reg";
    private int page = 1;
    private int total;
    private boolean hasMore;
    private boolean loading;
    private int requestSeq;

    public static void start(Context context, int tab) {
        Intent intent = new Intent(context, RecordsActivity.class);
        intent.putExtra(EXTRA_TAB, tab);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!ensureLoggedIn()) {
            return;
        }
        setContentView(R.layout.activity_records);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setupToolbar(toolbar, getString(R.string.records_title));

        tabs = findViewById(R.id.record_tabs);
        rvRecords = findViewById(R.id.rv_records);
        swipeRecords = findViewById(R.id.swipe_records);
        tvTotal = findViewById(R.id.tv_records_total);
        tvEmpty = findViewById(R.id.tv_records_empty);
        tvFooter = findViewById(R.id.tv_records_footer);

        int initialTab = getIntent().getIntExtra(EXTRA_TAB, TAB_REG);
        kind = initialTab == TAB_DEREG ? "dereg" : "reg";

        tabs.addTab(tabs.newTab().setText(R.string.records_tab_reg));
        tabs.addTab(tabs.newTab().setText(R.string.records_tab_dereg));
        if (tabs.getTabAt(initialTab) != null) {
            tabs.getTabAt(initialTab).select();
        }
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                String newKind = tab.getPosition() == TAB_DEREG ? "dereg" : "reg";
                if (!newKind.equals(kind)) {
                    kind = newKind;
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

        adapter = new RecordAdapter(this::showRecordDetail);
        rvRecords.setLayoutManager(new LinearLayoutManager(this));
        rvRecords.setAdapter(adapter);
        rvRecords.addOnScrollListener(new RecyclerView.OnScrollListener() {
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

        swipeRecords.setColorSchemeColors(getColor(R.color.primary));
        swipeRecords.setOnRefreshListener(() -> reload(true));

        loadMeta();
    }

    private void loadMeta() {
        showLoading();
        Async.run(this, () -> api.meta(true), new Async.Callback<Meta>() {
            @Override
            public void onSuccess(Meta data) {
                hideLoading();
                meta = data;
                adapter.setMeta(data);
                reload(false);
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                if (!handleAuthError(e)) {
                    UiUtil.toast(RecordsActivity.this, e.getMessage());
                    reload(false);
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // 列表加载
    // ------------------------------------------------------------------

    private String currentKind() {
        return "dereg".equals(kind) ? "dereg" : "reg";
    }

    private void reload(boolean fromUser) {
        final int seq = ++requestSeq;
        final String requestKind = currentKind();
        loading = true;
        tvEmpty.setVisibility(View.GONE);
        tvFooter.setText(R.string.loading);
        tvFooter.setVisibility(View.VISIBLE);
        Async.run(this, () -> api.listRecords(requestKind, "", 1, PAGE_SIZE),
                new Async.Callback<Page<AcctRecord>>() {
                    @Override
                    public void onSuccess(Page<AcctRecord> data) {
                        if (seq != requestSeq) {
                            return;
                        }
                        loading = false;
                        swipeRecords.setRefreshing(false);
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
                        swipeRecords.setRefreshing(false);
                        if (handleAuthError(e)) {
                            return;
                        }
                        UiUtil.toast(RecordsActivity.this, e.getMessage());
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
        final String requestKind = currentKind();
        loading = true;
        tvFooter.setText(R.string.loading);
        tvFooter.setVisibility(View.VISIBLE);
        Async.run(this, () -> api.listRecords(requestKind, "", nextPage, PAGE_SIZE),
                new Async.Callback<Page<AcctRecord>>() {
                    @Override
                    public void onSuccess(Page<AcctRecord> data) {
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
                        UiUtil.toast(RecordsActivity.this, e.getMessage());
                        tvFooter.setText(R.string.load_more_error);
                        tvFooter.setVisibility(View.VISIBLE);
                    }
                });
    }

    private void updateState() {
        int loaded = adapter.getItems().size();
        tvTotal.setText(getString(R.string.records_total, total, loaded));
        updateEmpty();
        if (hasMore || loaded == 0) {
            tvFooter.setVisibility(View.GONE);
        } else {
            tvFooter.setText(R.string.load_done);
            tvFooter.setVisibility(View.VISIBLE);
        }
    }

    private void updateEmpty() {
        tvEmpty.setVisibility(adapter.getItems().isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------
    // 记录详情 / 编辑 / 删除
    // ------------------------------------------------------------------

    private void showRecordDetail(AcctRecord record) {
        if (record == null) {
            return;
        }
        AccountDetailDialog.show(this, record.account, meta,
                getString(R.string.record_detail_title),
                AccountDetailDialog.BTN_EDIT | AccountDetailDialog.BTN_DELETE,
                new AccountDetailDialog.Listener() {
                    @Override
                    public void onEdit(com.tanbo.account.model.Account account) {
                        openRecordEditor(record);
                    }

                    @Override
                    public void onStatusChange(com.tanbo.account.model.Account account) {
                        // 记录详情不提供改状态
                    }

                    @Override
                    public void onDelete(com.tanbo.account.model.Account account) {
                        confirmDeleteRecord(record);
                    }
                });
    }

    private void openRecordEditor(AcctRecord record) {
        Intent intent = new Intent(this, AccountEditActivity.class);
        intent.putExtra(AccountEditActivity.EXTRA_RECORD_KIND, currentKind());
        intent.putExtra(AccountEditActivity.EXTRA_RECORD_ID, record.id);
        intent.putExtra(AccountEditActivity.EXTRA_ACCOUNT_JSON,
                record.account == null ? "" : record.account.toJson().toString());
        startActivityForResult(intent, REQ_EDIT_RECORD);
    }

    private void confirmDeleteRecord(AcctRecord record) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.record_delete_confirm_title)
                .setMessage(R.string.record_delete_confirm_message)
                .setPositiveButton(R.string.confirm, (dialog, which) -> deleteRecord(record))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void deleteRecord(AcctRecord record) {
        final String recordKind = currentKind();
        showLoading();
        Async.run(this, () -> {
            api.deleteRecord(recordKind, record.id);
            return Boolean.TRUE;
        }, new Async.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean data) {
                hideLoading();
                UiUtil.toast(RecordsActivity.this, getString(R.string.record_deleted));
                reload(false);
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                showError(e);
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_EDIT_RECORD && resultCode == RESULT_OK) {
            reload(false);
        }
    }

    // ------------------------------------------------------------------
    // 导出
    // ------------------------------------------------------------------

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_records, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == R.id.action_records_export) {
            exportRecords();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** 下载当前 Tab 的 xlsx，写入 cache/exports 后用 FileProvider 分享 */
    private void exportRecords() {
        final String requestKind = currentKind();
        showLoading(getString(R.string.records_exporting));
        Async.run(this, () -> {
            byte[] bytes = api.exportRecords(requestKind);
            return saveToCache(bytes, api.exportRecordsFileName(requestKind));
        }, new Async.Callback<File>() {
            @Override
            public void onSuccess(File file) {
                hideLoading();
                UiUtil.toast(RecordsActivity.this, getString(R.string.records_export_done));
                shareFile(file);
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                if (handleAuthError(e)) {
                    return;
                }
                UiUtil.toast(RecordsActivity.this,
                        getString(R.string.records_export_failed, e.getMessage()));
            }
        });
    }

    private File saveToCache(byte[] data, String fileName) throws IOException {
        File dir = new File(getCacheDir(), "exports");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建缓存目录");
        }
        File file = new File(dir, fileName);
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(data);
            out.flush();
        } finally {
            out.close();
        }
        return file;
    }

    private void shareFile(File file) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType(XLSX_MIME);
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent,
                    getString(R.string.records_export_chooser)));
        } catch (ActivityNotFoundException e) {
            UiUtil.toast(this, getString(R.string.records_export_no_app));
        } catch (Exception e) {
            String detail = e.getMessage() == null ? "" : e.getMessage();
            UiUtil.toast(this, getString(R.string.records_export_failed, detail));
        }
    }
}
