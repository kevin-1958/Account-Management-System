package com.tanbo.account.ui;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.appbar.MaterialToolbar;
import com.tanbo.account.BuildConfig;
import com.tanbo.account.R;
import com.tanbo.account.model.User;
import com.tanbo.account.net.ApiClient;
import com.tanbo.account.net.ApiException;
import com.tanbo.account.net.DiscoveryClient;
import com.tanbo.account.util.Async;
import com.tanbo.account.util.UiUtil;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 设置页：服务器地址、账号信息、修改密码、关于、退出登录 */
public class SettingsActivity extends BaseActivity {

    private EditText etServer;
    private EditText etOldPassword;
    private EditText etNewPassword;
    private EditText etConfirmPassword;
    private CheckBox cbTrustSelfSigned;
    private TextView tvHealth;
    private TextView tvAccount;
    private TextView tvVersion;
    private TextView tvApi;

    private boolean changingPassword;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!ensureLoggedIn()) {
            return;
        }
        setContentView(R.layout.activity_settings);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setupToolbar(toolbar, getString(R.string.settings_title));

        etServer = findViewById(R.id.et_settings_server);
        etOldPassword = findViewById(R.id.et_old_password);
        etNewPassword = findViewById(R.id.et_new_password);
        etConfirmPassword = findViewById(R.id.et_confirm_password);
        cbTrustSelfSigned = findViewById(R.id.cb_trust_self_signed);
        tvHealth = findViewById(R.id.tv_settings_health);
        tvAccount = findViewById(R.id.tv_settings_account);
        tvVersion = findViewById(R.id.tv_settings_version);
        tvApi = findViewById(R.id.tv_settings_api);

        etServer.setText(session.getBaseUrl());
        etServer.setSelection(etServer.getText().length());

        if (cbTrustSelfSigned != null) {
            cbTrustSelfSigned.setChecked(session.getTrustSelfSigned());
            cbTrustSelfSigned.setOnCheckedChangeListener((buttonView, isChecked) ->
                    session.setTrustSelfSigned(isChecked));
        }

        tvVersion.setText(getString(R.string.settings_version, BuildConfig.VERSION_NAME));
        updateApiAddress();
        renderAccount();

        findViewById(R.id.btn_settings_save).setOnClickListener(v -> saveServer());
        findViewById(R.id.btn_settings_scan).setOnClickListener(v -> scanServers());
        findViewById(R.id.btn_settings_test).setOnClickListener(v -> testConnection());
        findViewById(R.id.btn_change_password).setOnClickListener(v -> changePassword());
        findViewById(R.id.btn_settings_logout).setOnClickListener(v -> confirmLogout());

        loadProfile();
    }

    private void updateApiAddress() {
        String base = session.getBaseUrl();
        tvApi.setText(getString(R.string.settings_api_address,
                base == null || base.isEmpty() ? "-" : base + "/api"));
    }

    private void renderAccount() {
        String role = session.getRole();
        String roleLabel = "admin".equalsIgnoreCase(role)
                ? getString(R.string.settings_role_admin) : getString(R.string.settings_role_user);
        String name = session.getName();
        tvAccount.setText(getString(R.string.settings_account_info,
                emptyToDash(session.getUsername()),
                emptyToDash(name),
                roleLabel));
    }

    private String emptyToDash(String value) {
        return TextUtils.isEmpty(value) ? "-" : value;
    }

    private void loadProfile() {
        Async.run(this, () -> api.me(), new Async.Callback<User>() {
            @Override
            public void onSuccess(User user) {
                if (user == null) {
                    return;
                }
                session.updateUser(user.username, user.name, user.role);
                renderAccount();
            }

            @Override
            public void onError(ApiException e) {
                // 账号信息加载失败不影响设置页其他功能，登录态问题统一跳登录页
                handleAuthError(e);
            }
        });
    }

    private void saveServer() {
        String normalized = ApiClient.normalizeBaseUrl(etServer.getText().toString());
        if (normalized.isEmpty() || !ApiClient.isValidBaseUrl(normalized)) {
            UiUtil.toast(this, getString(R.string.login_invalid_server));
            return;
        }
        etServer.setText(normalized);
        if (normalized.equals(session.getBaseUrl())) {
            updateApiAddress();
            UiUtil.toast(this, getString(R.string.settings_server_saved));
            return;
        }
        session.setBaseUrl(normalized);
        session.clearAuth();
        updateApiAddress();
        UiUtil.toast(this, getString(R.string.settings_server_changed));
        gotoLogin();
    }

    private void scanServers() {
        showLoading(getString(R.string.scanning));
        Async.run(this, DiscoveryClient::discover,
                new Async.Callback<List<DiscoveryClient.Server>>() {
                    @Override
                    public void onSuccess(List<DiscoveryClient.Server> servers) {
                        hideLoading();
                        if (servers == null || servers.isEmpty()) {
                            UiUtil.toast(SettingsActivity.this, getString(R.string.scan_empty));
                            return;
                        }
                        final List<DiscoveryClient.Server> found = new ArrayList<>(servers);
                        final String[] labels = new String[found.size()];
                        for (int i = 0; i < found.size(); i++) {
                            labels[i] = found.get(i).display();
                        }
                        new AlertDialog.Builder(SettingsActivity.this)
                                .setTitle(getString(R.string.choose_server, labels.length))
                                .setItems(labels, (dialog, which) -> {
                                    etServer.setText(found.get(which).address());
                                    etServer.setSelection(etServer.getText().length());
                                })
                                .setNegativeButton(R.string.cancel, null)
                                .show();
                    }

                    @Override
                    public void onError(ApiException e) {
                        hideLoading();
                        UiUtil.toast(SettingsActivity.this,
                                getString(R.string.scan_failed, e.getMessage()));
                    }
                });
    }

    private void testConnection() {
        String normalized = ApiClient.normalizeBaseUrl(etServer.getText().toString());
        if (!normalized.equals(session.getBaseUrl())) {
            UiUtil.toast(this, getString(R.string.settings_test_first));
            return;
        }
        showLoading();
        Async.run(this, () -> api.health(), new Async.Callback<JSONObject>() {
            @Override
            public void onSuccess(JSONObject data) {
                hideLoading();
                tvHealth.setVisibility(View.VISIBLE);
                tvHealth.setText(getString(R.string.settings_test_ok,
                        data.optString("app", "-"),
                        data.optString("version", "-"),
                        data.optString("name", "-")));
            }

            @Override
            public void onError(ApiException e) {
                hideLoading();
                tvHealth.setVisibility(View.VISIBLE);
                tvHealth.setText(getString(R.string.settings_health_failed, e.getMessage()));
            }
        });
    }

    private void changePassword() {
        if (changingPassword) {
            return;
        }
        String oldPassword = etOldPassword.getText().toString();
        String newPassword = etNewPassword.getText().toString();
        String confirmPassword = etConfirmPassword.getText().toString();

        if (TextUtils.isEmpty(oldPassword) || TextUtils.isEmpty(newPassword)) {
            UiUtil.toast(this, getString(R.string.settings_password_empty));
            return;
        }
        if (newPassword.length() < 8 || newPassword.length() > 64) {
            UiUtil.toast(this, getString(R.string.settings_password_short));
            return;
        }
        if (!containsLetterAndDigit(newPassword)) {
            UiUtil.toast(this, getString(R.string.settings_password_mixed));
            return;
        }
        if (!newPassword.equals(confirmPassword)) {
            UiUtil.toast(this, getString(R.string.settings_password_mismatch));
            return;
        }

        changingPassword = true;
        showLoading();
        UiUtil.hideKeyboard(this, etConfirmPassword);
        Async.run(this, () -> api.changePassword(oldPassword, newPassword),
                new Async.Callback<String>() {
                    @Override
                    public void onSuccess(String token) {
                        changingPassword = false;
                        hideLoading();
                        UiUtil.toast(SettingsActivity.this,
                                getString(R.string.settings_password_success));
                        if (token != null && !token.isEmpty()) {
                            // 服务端已下发新 token，保存后可继续使用，无需重新登录
                            session.updateToken(token);
                            etOldPassword.setText("");
                            etNewPassword.setText("");
                            etConfirmPassword.setText("");
                        } else {
                            session.clearAuth();
                            gotoLogin();
                        }
                    }

                    @Override
                    public void onError(ApiException e) {
                        changingPassword = false;
                        hideLoading();
                        showError(e);
                    }
                });
    }

    /** 新密码必须同时包含字母和数字（与服务端校验一致） */
    private static boolean containsLetterAndDigit(String value) {
        boolean letter = false;
        boolean digit = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isLetter(c)) {
                letter = true;
            } else if (Character.isDigit(c)) {
                digit = true;
            }
            if (letter && digit) {
                return true;
            }
        }
        return false;
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.menu_logout)
                .setMessage(R.string.logout_confirm_message)
                .setPositiveButton(R.string.confirm, (dialog, which) -> doLogout())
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
                finishLogout();
            }

            @Override
            public void onError(ApiException e) {
                finishLogout();
            }
        });
    }

    private void finishLogout() {
        hideLoading();
        session.clearAuth();
        ApiClient.get(this).invalidateMeta();
        UiUtil.toast(this, getString(R.string.logout_done));
        gotoLogin();
    }
}
