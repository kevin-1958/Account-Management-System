package com.tanbo.account.ui;

import android.app.Dialog;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.appbar.MaterialToolbar;
import com.tanbo.account.R;
import com.tanbo.account.model.Account;
import com.tanbo.account.model.Meta;
import com.tanbo.account.model.Page;
import com.tanbo.account.net.ApiException;
import com.tanbo.account.ui.adapter.AccountPickAdapter;
import com.tanbo.account.util.Async;
import com.tanbo.account.util.UiUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 账号交接：选择账号（可从主页面带入已勾选的 id）、选择目标团队（可新建）、
 * 目标主持、备注，提交到 POST /api/handovers。
 */
public class HandoverActivity extends BaseActivity {

    public static final String EXTRA_IDS = "extra_ids";

    private static final int ACCOUNT_PAGE_SIZE = 500;

    private RecyclerView rvPick;
    private SwipeRefreshLayout swipePick;
    private TextView tvHandoverTip;
    private TextView tvPickEmpty;
    private Spinner spTeam;
    private AutoCompleteTextView etHost;
    private CheckBox cbClearHost;
    private EditText etRemark;
    private Button btnNewTeam;
    private Button btnSubmit;

    private AccountPickAdapter pickAdapter;
    private Meta meta;

    private final List<String> teamValues = new ArrayList<>();
    private final List<String> teamLabels = new ArrayList<>();
    private final List<String> initialIds = new ArrayList<>();

    private boolean submitting;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!ensureLoggedIn()) {
            return;
        }
        setContentView(R.layout.activity_handover);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setupToolbar(toolbar, getString(R.string.handover_title));

        ArrayList<String> ids = getIntent().getStringArrayListExtra(EXTRA_IDS);
        if (ids != null) {
            initialIds.addAll(ids);
        }

        rvPick = findViewById(R.id.rv_pick);
        swipePick = findViewById(R.id.swipe_pick);
        tvHandoverTip = findViewById(R.id.tv_handover_tip);
        tvPickEmpty = findViewById(R.id.tv_pick_empty);
        spTeam = findViewById(R.id.sp_handover_team);
        etHost = findViewById(R.id.et_handover_host);
        cbClearHost = findViewById(R.id.cb_clear_host);
        etRemark = findViewById(R.id.et_handover_remark);
        btnNewTeam = findViewById(R.id.btn_new_team);
        btnSubmit = findViewById(R.id.btn_handover_submit);

        pickAdapter = new AccountPickAdapter(count ->
                tvHandoverTip.setText(getString(R.string.selected_count, count)));
        rvPick.setLayoutManager(new LinearLayoutManager(this));
        rvPick.setAdapter(pickAdapter);

        swipePick.setColorSchemeColors(getColor(R.color.primary));
        swipePick.setOnRefreshListener(this::loadData);
        btnNewTeam.setOnClickListener(v -> showCreateTeamDialog());
        btnSubmit.setOnClickListener(v -> submit());
        cbClearHost.setOnCheckedChangeListener((buttonView, isChecked) -> {
            // 勾选「清空账号主持」时，目标主持输入框不再生效
            etHost.setEnabled(!isChecked);
            if (isChecked) {
                etHost.setText("");
            }
        });

        loadData();
    }

    private void loadData() {
        showLoading();
        Async.run(this, () -> {
            Loaded loaded = new Loaded();
            loaded.meta = api.meta(true);
            if (initialIds.isEmpty()) {
                Page<Account> page = api.listAccounts("", "", "", 1, ACCOUNT_PAGE_SIZE);
                loaded.accounts.addAll(page.list);
            } else {
                for (String id : initialIds) {
                    try {
                        loaded.accounts.add(api.getAccount(id));
                    } catch (ApiException ignored) {
                        // 账号可能已被删除，跳过
                    }
                }
            }
            return loaded;
        }, new Async.Callback<Loaded>() {
            @Override
            public void onSuccess(Loaded data) {
                hideLoading();
                swipePick.setRefreshing(false);
                meta = data.meta;
                buildTeamSpinner();
                pickAdapter.setMeta(meta);
                pickAdapter.setItems(data.accounts, initialIds);
                boolean empty = data.accounts.isEmpty();
                tvPickEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
                tvPickEmpty.setText(initialIds.isEmpty()
                        ? R.string.handover_empty_list : R.string.account_not_found);
                btnSubmit.setEnabled(!empty);
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                swipePick.setRefreshing(false);
                showError(e);
            }
        });
    }

    private void buildTeamSpinner() {
        teamValues.clear();
        teamLabels.clear();
        // "" = 不修改；"__none__" = 收回为未分团（与 API.md 约定一致）
        teamValues.add("");
        teamLabels.add(getString(R.string.handover_team_keep));
        teamValues.add("__none__");
        teamLabels.add(getString(R.string.handover_team_none));
        if (meta != null) {
            for (String team : meta.teams) {
                if (!team.isEmpty()) {
                    teamValues.add(team);
                    teamLabels.add(team);
                }
            }
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, R.layout.spinner_item, teamLabels);
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spTeam.setAdapter(adapter);

        if (meta != null && etHost.getAdapter() == null) {
            ArrayAdapter<String> hostAdapter = new ArrayAdapter<>(
                    this, R.layout.spinner_dropdown_item, meta.hosts);
            etHost.setAdapter(hostAdapter);
            etHost.setThreshold(1);
        }
    }

    private void showCreateTeamDialog() {
        LinearLayout container = new LinearLayout(this);
        int horizontal = (int) (getResources().getDisplayMetrics().density * 20);
        container.setPadding(horizontal, 0, horizontal, 0);
        final EditText input = new EditText(this);
        input.setHint(R.string.new_team_hint);
        input.setSingleLine(true);
        container.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.new_team_title)
                .setView(container)
                .setPositiveButton(R.string.confirm, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    final String name = input.getText().toString().trim();
                    if (TextUtils.isEmpty(name)) {
                        UiUtil.toast(this, getString(R.string.new_team_empty));
                        return;
                    }
                    showLoading();
                    Async.run(this, () -> api.createTeam(name),
                            new Async.Callback<List<String>>() {
                                @Override
                                public void onSuccess(List<String> teams) {
                                    hideLoading();
                                    dialog.dismiss();
                                    if (meta == null) {
                                        meta = new Meta();
                                    }
                                    meta.teams = new ArrayList<>(teams);
                                    buildTeamSpinner();
                                    int index = teamValues.indexOf(name);
                                    if (index >= 0) {
                                        spTeam.setSelection(index);
                                    }
                                    UiUtil.toast(HandoverActivity.this,
                                            getString(R.string.team_added, name));
                                }

                                @Override
                                public void onError(ApiException e) {
                                    hideLoading();
                                    showError(e);
                                }
                            });
                }));
        dialog.show();
    }

    private void submit() {
        if (submitting) {
            return;
        }
        final List<String> ids = pickAdapter.getSelectedIds();
        if (ids.isEmpty()) {
            UiUtil.toast(this, getString(R.string.handover_no_selection));
            return;
        }
        int position = spTeam.getSelectedItemPosition();
        final String toTeam = position >= 0 && position < teamValues.size()
                ? teamValues.get(position) : "";
        final String toHost;
        if (cbClearHost.isChecked()) {
            toHost = "__none__";
        } else {
            toHost = etHost.getText().toString().trim();
        }
        final String remark = etRemark.getText().toString().trim();

        if (toTeam.isEmpty() && toHost.isEmpty()) {
            UiUtil.toast(this, getString(R.string.handover_need_target));
            return;
        }
        submitting = true;
        showLoading();
        UiUtil.hideKeyboard(this, etRemark);
        Async.run(this, () -> api.handover(ids, toTeam, toHost, remark),
                new Async.Callback<Integer>() {
                    @Override
                    public void onSuccess(Integer updated) {
                        submitting = false;
                        hideLoading();
                        UiUtil.toast(HandoverActivity.this,
                                getString(R.string.handover_success, updated));
                        setResult(RESULT_OK);
                        finish();
                    }

                    @Override
                    public void onError(ApiException e) {
                        submitting = false;
                        hideLoading();
                        showError(e);
                    }
                });
    }

    /** 一次性加载的元数据与账号列表 */
    private static class Loaded {
        Meta meta = new Meta();
        final List<Account> accounts = new ArrayList<>();
    }
}
