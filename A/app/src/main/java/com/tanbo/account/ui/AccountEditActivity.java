package com.tanbo.account.ui;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.appbar.MaterialToolbar;
import com.tanbo.account.R;
import com.tanbo.account.model.Account;
import com.tanbo.account.model.Meta;
import com.tanbo.account.model.StatusDef;
import com.tanbo.account.net.ApiException;
import com.tanbo.account.util.Async;
import com.tanbo.account.util.UiUtil;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 新增 / 编辑账号，同时兼顾「账号记录」编辑：
 * 传入 recordKind + recordId + account JSON 时，保存改为 PUT /api/records/{kind}/{id}，
 * 删除改为 DELETE /api/records/{kind}/{id}，不会影响普通账号新增/编辑流程。
 */
public class AccountEditActivity extends BaseActivity {

    public static final String EXTRA_ID = "extra_id";
    /** 记录类型：reg（新增账号记录）/ dereg（账号注销记录） */
    public static final String EXTRA_RECORD_KIND = "extra_record_kind";
    public static final String EXTRA_RECORD_ID = "extra_record_id";
    public static final String EXTRA_ACCOUNT_JSON = "extra_account_json";
    public static final int REQUEST = 1001;

    private EditText etCardNo;
    private EditText etOwnerName;
    private AutoCompleteTextView etSource;
    private EditText etLocation;
    private EditText etRealName;
    private EditText etDouyinName;
    private EditText etUid;
    private EditText etDouyinId;
    private EditText etGuild;
    private Spinner spStatus;
    private Spinner spTeam;
    private AutoCompleteTextView etHost;
    private EditText etRemark;
    private Button btnSave;
    private Button btnDelete;
    private TextView tvMeta;

    private final List<String> statusKeys = new ArrayList<>();
    private final List<String> statusLabels = new ArrayList<>();
    private final List<String> teamValues = new ArrayList<>();
    private final List<String> teamLabels = new ArrayList<>();

    private Meta meta;
    private Account account;
    private String accountId;

    /** 记录模式（编辑账号记录快照） */
    private String recordKind = "";
    private String recordId = "";

    private boolean saving;

    private boolean isRecordMode() {
        return !TextUtils.isEmpty(recordKind) && !TextUtils.isEmpty(recordId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!ensureLoggedIn()) {
            return;
        }
        setContentView(R.layout.activity_account_edit);

        Intent intent = getIntent();
        accountId = intent.getStringExtra(EXTRA_ID);
        recordKind = intent.getStringExtra(EXTRA_RECORD_KIND);
        recordId = intent.getStringExtra(EXTRA_RECORD_ID);
        if (recordKind == null) {
            recordKind = "";
        }
        if (recordId == null) {
            recordId = "";
        }
        boolean recordMode = isRecordMode();
        boolean isNew = !recordMode && TextUtils.isEmpty(accountId);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        int titleRes;
        if (recordMode) {
            titleRes = "dereg".equals(recordKind)
                    ? R.string.record_edit_dereg : R.string.record_edit_reg;
        } else {
            titleRes = isNew ? R.string.new_account : R.string.edit_account;
        }
        setupToolbar(toolbar, getString(titleRes));

        etCardNo = findViewById(R.id.et_card_no);
        etOwnerName = findViewById(R.id.et_owner_name);
        etSource = findViewById(R.id.et_source);
        etLocation = findViewById(R.id.et_location);
        etRealName = findViewById(R.id.et_real_name);
        etDouyinName = findViewById(R.id.et_douyin_name);
        etUid = findViewById(R.id.et_uid);
        etDouyinId = findViewById(R.id.et_douyin_id);
        etGuild = findViewById(R.id.et_guild);
        spStatus = findViewById(R.id.sp_status);
        spTeam = findViewById(R.id.sp_team);
        etHost = findViewById(R.id.et_host);
        etRemark = findViewById(R.id.et_remark);
        btnSave = findViewById(R.id.btn_save);
        btnDelete = findViewById(R.id.btn_delete);
        tvMeta = findViewById(R.id.tv_meta);

        // 新增账号时没有删除按钮；编辑账号 / 编辑记录都有
        btnDelete.setVisibility(isNew ? View.GONE : View.VISIBLE);
        btnSave.setOnClickListener(v -> save());
        btnDelete.setOnClickListener(v -> confirmDelete());

        loadMeta();
    }

    /** 先取元数据（状态/团队/来源/主持），编辑时再取账号详情 */
    private void loadMeta() {
        showLoading();
        Async.run(this, () -> api.meta(true), new Async.Callback<Meta>() {
            @Override
            public void onSuccess(Meta data) {
                meta = data;
                buildSpinners();
                if (isRecordMode()) {
                    hideLoading();
                    fillFromRecordJson();
                } else if (accountId == null) {
                    hideLoading();
                } else {
                    loadAccount();
                }
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                showError(e);
            }
        });
    }

    /** 记录模式：直接用 Intent 传入的快照 JSON 填表，不再请求账号详情 */
    private void fillFromRecordJson() {
        String json = getIntent().getStringExtra(EXTRA_ACCOUNT_JSON);
        Account snapshot = new Account();
        if (!TextUtils.isEmpty(json)) {
            try {
                snapshot = Account.from(new JSONObject(json));
            } catch (Exception ignored) {
                // JSON 损坏时按空账号处理，用户可手工补填
            }
        }
        account = snapshot;
        fillForm(snapshot);
        tvMeta.setVisibility(View.GONE);
    }

    private void buildSpinners() {
        statusKeys.clear();
        statusLabels.clear();
        teamValues.clear();
        teamLabels.clear();

        if (meta != null) {
            for (StatusDef status : meta.statuses) {
                statusKeys.add(status.key);
                statusLabels.add(status.label);
            }
        }
        if (statusKeys.isEmpty()) {
            statusKeys.add("other");
            statusLabels.add(getString(R.string.label_unknown));
        }

        teamValues.add("");
        teamLabels.add(getString(R.string.label_no_team));
        if (meta != null) {
            for (String team : meta.teams) {
                if (!team.isEmpty()) {
                    teamValues.add(team);
                    teamLabels.add(team);
                }
            }
        }

        ArrayAdapter<String> statusAdapter = new ArrayAdapter<>(
                this, R.layout.spinner_item, statusLabels);
        statusAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spStatus.setAdapter(statusAdapter);

        ArrayAdapter<String> teamAdapter = new ArrayAdapter<>(
                this, R.layout.spinner_item, teamLabels);
        teamAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spTeam.setAdapter(teamAdapter);

        if (meta != null) {
            ArrayAdapter<String> sourceAdapter = new ArrayAdapter<>(
                    this, R.layout.spinner_dropdown_item, meta.sources);
            etSource.setAdapter(sourceAdapter);
            etSource.setThreshold(1);
            ArrayAdapter<String> hostAdapter = new ArrayAdapter<>(
                    this, R.layout.spinner_dropdown_item, meta.hosts);
            etHost.setAdapter(hostAdapter);
            etHost.setThreshold(1);
        }
    }

    private void loadAccount() {
        showLoading();
        Async.run(this, () -> api.getAccount(accountId), new Async.Callback<Account>() {
            @Override
            public void onSuccess(Account data) {
                hideLoading();
                account = data;
                fillForm(data);
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                if (handleAuthError(e)) {
                    return;
                }
                UiUtil.toast(AccountEditActivity.this, e.getMessage());
                if (e.getCode() == 2001) {
                    finish();
                }
            }
        });
    }

    private void fillForm(Account data) {
        etCardNo.setText(data.cardNo);
        etOwnerName.setText(data.ownerName);
        etSource.setText(data.source);
        etLocation.setText(data.location);
        etRealName.setText(data.realName);
        etDouyinName.setText(data.douyinName);
        etUid.setText(data.uid);
        etDouyinId.setText(data.douyinId);
        etGuild.setText(data.guild);
        etHost.setText(data.host);
        etRemark.setText(data.remark);

        int statusIndex = statusKeys.indexOf(data.status);
        spStatus.setSelection(statusIndex >= 0 ? statusIndex : 0);
        int teamIndex = teamValues.indexOf(data.team);
        spTeam.setSelection(teamIndex >= 0 ? teamIndex : 0);

        tvMeta.setVisibility(View.VISIBLE);
        tvMeta.setText(getString(R.string.account_meta, data.id,
                UiUtil.formatTime(data.updatedAt)));
    }

    /** 从表单读出完整账号（保留快照里的 id / 注销倒计时等不可编辑字段） */
    private Account readForm() {
        final Account target = account == null ? new Account() : account.copy();
        target.cardNo = etCardNo.getText().toString().trim();
        target.ownerName = etOwnerName.getText().toString().trim();
        target.source = etSource.getText().toString().trim();
        target.location = etLocation.getText().toString().trim();
        target.realName = etRealName.getText().toString().trim();
        target.douyinName = etDouyinName.getText().toString().trim();
        target.uid = etUid.getText().toString().trim();
        target.douyinId = etDouyinId.getText().toString().trim();
        target.guild = etGuild.getText().toString().trim();
        target.host = etHost.getText().toString().trim();
        target.remark = etRemark.getText().toString().trim();

        int statusPosition = spStatus.getSelectedItemPosition();
        if (statusPosition >= 0 && statusPosition < statusKeys.size()) {
            target.status = statusKeys.get(statusPosition);
        }
        int teamPosition = spTeam.getSelectedItemPosition();
        if (teamPosition >= 0 && teamPosition < teamValues.size()) {
            target.team = teamValues.get(teamPosition);
        }
        return target;
    }

    private void save() {
        if (saving) {
            return;
        }
        boolean recordMode = isRecordMode();
        if (!recordMode && accountId != null && account == null) {
            UiUtil.toast(this, getString(R.string.account_load_failed));
            return;
        }

        final Account target = readForm();
        if (!recordMode) {
            if (TextUtils.isEmpty(target.cardNo)) {
                UiUtil.toast(this, getString(R.string.card_no_required));
                etCardNo.requestFocus();
                return;
            }
        } else if (TextUtils.isEmpty(target.cardNo) && TextUtils.isEmpty(target.douyinName)
                && TextUtils.isEmpty(target.uid) && TextUtils.isEmpty(target.douyinId)) {
            // 记录快照允许卡号为空，但至少要有一项可辨识信息
            UiUtil.toast(this, getString(R.string.record_no_account));
            etCardNo.requestFocus();
            return;
        }

        saving = true;
        showLoading();
        UiUtil.hideKeyboard(this, etCardNo);
        if (recordMode) {
            final String kind = recordKind;
            final String id = recordId;
            Async.run(this, () -> {
                api.updateRecord(kind, id, target);
                return Boolean.TRUE;
            }, new Async.Callback<Boolean>() {
                @Override
                public void onSuccess(Boolean data) {
                    saving = false;
                    hideLoading();
                    UiUtil.toast(AccountEditActivity.this, getString(R.string.record_updated));
                    setResult(RESULT_OK);
                    finish();
                }

                @Override
                public void onError(ApiException e) {
                    saving = false;
                    hideLoading();
                    showError(e);
                }
            });
            return;
        }

        final boolean isNew = accountId == null;
        Async.run(this,
                () -> isNew ? api.createAccount(target) : api.updateAccount(target),
                new Async.Callback<Account>() {
                    @Override
                    public void onSuccess(Account data) {
                        saving = false;
                        hideLoading();
                        UiUtil.toast(AccountEditActivity.this,
                                getString(isNew ? R.string.create_success : R.string.update_success));
                        setResult(RESULT_OK);
                        finish();
                    }

                    @Override
                    public void onError(ApiException e) {
                        saving = false;
                        hideLoading();
                        showError(e);
                    }
                });
    }

    private void confirmDelete() {
        if (isRecordMode()) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.record_delete_confirm_title)
                    .setMessage(R.string.record_delete_confirm_message)
                    .setPositiveButton(R.string.confirm, (dialog, which) -> doDeleteRecord())
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return;
        }
        if (account == null) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.delete_confirm_title)
                .setMessage(getString(R.string.delete_confirm_message, account.label()))
                .setPositiveButton(R.string.confirm, (dialog, which) -> doDelete())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void doDeleteRecord() {
        if (saving) {
            return;
        }
        saving = true;
        showLoading();
        final String kind = recordKind;
        final String id = recordId;
        Async.run(this, () -> {
            api.deleteRecord(kind, id);
            return Boolean.TRUE;
        }, new Async.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean data) {
                saving = false;
                hideLoading();
                UiUtil.toast(AccountEditActivity.this, getString(R.string.record_deleted));
                setResult(RESULT_OK);
                finish();
            }

            @Override
            public void onError(ApiException e) {
                saving = false;
                hideLoading();
                showError(e);
            }
        });
    }

    private void doDelete() {
        if (accountId == null || saving) {
            return;
        }
        saving = true;
        showLoading();
        Async.run(this, () -> {
            api.deleteAccount(accountId);
            return Boolean.TRUE;
        }, new Async.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean data) {
                saving = false;
                hideLoading();
                UiUtil.toast(AccountEditActivity.this, getString(R.string.delete_success));
                setResult(RESULT_OK);
                finish();
            }

            @Override
            public void onError(ApiException e) {
                saving = false;
                hideLoading();
                showError(e);
            }
        });
    }
}
