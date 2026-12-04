package com.tanbo.account.ui;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;

import androidx.appcompat.app.AlertDialog;

import com.tanbo.account.R;
import com.tanbo.account.model.LoginResult;
import com.tanbo.account.net.ApiClient;
import com.tanbo.account.net.ApiException;
import com.tanbo.account.net.DiscoveryClient;
import com.tanbo.account.util.Async;
import com.tanbo.account.util.UiUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 登录页：服务器地址（可扫描局域网）、用户名、密码、记住密码。
 * 已登录（本地有 token）时直接进入主页面。
 */
public class LoginActivity extends BaseActivity {

    private EditText etServer;
    private EditText etUsername;
    private EditText etPassword;
    private CheckBox cbRemember;
    private Button btnLogin;
    private Button btnScan;

    private boolean loggingIn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (session.isLoggedIn()) {
            gotoMain();
            return;
        }

        setContentView(R.layout.activity_login);
        etServer = findViewById(R.id.et_server);
        etUsername = findViewById(R.id.et_username);
        etPassword = findViewById(R.id.et_password);
        cbRemember = findViewById(R.id.cb_remember);
        btnLogin = findViewById(R.id.btn_login);
        btnScan = findViewById(R.id.btn_scan);

        String baseUrl = session.getBaseUrl();
        etServer.setText(TextUtils.isEmpty(baseUrl) ? "" : baseUrl);
        etUsername.setText(session.getUsername());
        boolean remember = session.isRememberPassword();
        cbRemember.setChecked(remember);
        if (remember && !TextUtils.isEmpty(session.getSavedPassword())) {
            etPassword.setText(session.getSavedPassword());
        }

        btnLogin.setOnClickListener(v -> doLogin());
        btnScan.setOnClickListener(v -> scanServers());
        etPassword.setOnEditorActionListener((v, actionId, event) -> {
            doLogin();
            return true;
        });
    }

    /** 扫描局域网服务器（1.5 秒超时），结果以列表弹出供选择 */
    private void scanServers() {
        showLoading(getString(R.string.scanning));
        Async.run(this, DiscoveryClient::discover,
                new Async.Callback<List<DiscoveryClient.Server>>() {
                    @Override
                    public void onSuccess(List<DiscoveryClient.Server> servers) {
                        hideLoading();
                        if (servers == null || servers.isEmpty()) {
                            UiUtil.toast(LoginActivity.this, getString(R.string.scan_empty));
                            return;
                        }
                        final List<DiscoveryClient.Server> found = new ArrayList<>(servers);
                        final String[] labels = new String[found.size()];
                        for (int i = 0; i < found.size(); i++) {
                            labels[i] = found.get(i).display();
                        }
                        UiUtil.hideKeyboard(LoginActivity.this, etServer);
                        new AlertDialog.Builder(LoginActivity.this)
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
                        UiUtil.toast(LoginActivity.this,
                                getString(R.string.scan_failed, e.getMessage()));
                    }
                });
    }

    private void doLogin() {
        if (loggingIn) {
            return;
        }
        String rawServer = etServer.getText().toString().trim();
        String server = ApiClient.normalizeBaseUrl(rawServer);
        String username = etUsername.getText().toString().trim();
        String password = etPassword.getText().toString();

        if (TextUtils.isEmpty(server)) {
            UiUtil.toast(this, getString(R.string.login_invalid_server));
            return;
        }
        if (!ApiClient.isValidBaseUrl(server)) {
            UiUtil.toast(this, getString(R.string.login_invalid_server));
            return;
        }
        if (TextUtils.isEmpty(username) || TextUtils.isEmpty(password)) {
            UiUtil.toast(this, getString(R.string.login_required));
            return;
        }

        // 先保存规范化后的服务器地址，之后所有请求都基于它
        session.setBaseUrl(server);
        etServer.setText(server);

        final boolean remember = cbRemember.isChecked();
        loggingIn = true;
        btnLogin.setEnabled(false);
        showLoading();
        UiUtil.hideKeyboard(this, etPassword);

        Async.run(this, () -> api.login(username, password),
                new Async.Callback<LoginResult>() {
                    @Override
                    public void onSuccess(LoginResult data) {
                        loggingIn = false;
                        btnLogin.setEnabled(true);
                        hideLoading();
                        session.saveLogin(data);
                        session.setRememberPassword(remember);
                        session.setSavedPassword(remember ? password : "");
                        UiUtil.toast(LoginActivity.this, getString(R.string.login_success));
                        gotoMain();
                    }

                    @Override
                    public void onError(ApiException e) {
                        loggingIn = false;
                        btnLogin.setEnabled(true);
                        hideLoading();
                        // 登录失败不跳转，直接提示服务端返回的错误信息
                        UiUtil.toast(LoginActivity.this, e.getMessage());
                    }
                });
    }

    private void gotoMain() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从主页面退出登录返回时，清空密码框以外的状态即可
        View view = findViewById(R.id.btn_login);
        if (view != null) {
            view.setEnabled(true);
        }
        loggingIn = false;
    }
}
