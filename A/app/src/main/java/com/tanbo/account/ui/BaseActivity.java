package com.tanbo.account.ui;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.Window;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.tanbo.account.R;
import com.tanbo.account.data.Session;
import com.tanbo.account.net.ApiClient;
import com.tanbo.account.net.ApiException;
import com.tanbo.account.util.UiUtil;

/**
 * 所有页面的基类：统一持有 Session / ApiClient，统一处理加载弹窗、
 * 网络错误提示以及登录过期（HTTP 401 / code 1004）自动跳回登录页。
 */
public abstract class BaseActivity extends AppCompatActivity {

    protected Session session;
    protected ApiClient api;

    private Dialog loadingDialog;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        session = Session.get(this);
        api = ApiClient.get(this);
    }

    /** 设置 Toolbar 为 ActionBar，并显示返回箭头 */
    protected void setupToolbar(Toolbar toolbar, String title) {
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
    }

    protected void setupToolbar(Toolbar toolbar, int titleRes) {
        setupToolbar(toolbar, getString(titleRes));
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    protected void showLoading() {
        showLoading(getString(R.string.loading));
    }

    protected void showLoading(String message) {
        hideLoading();
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_loading);
        dialog.setCancelable(false);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
        TextView tv = dialog.findViewById(R.id.tv_loading);
        if (tv != null && message != null) {
            tv.setText(message);
        }
        loadingDialog = dialog;
        try {
            dialog.show();
        } catch (Exception ignored) {
            loadingDialog = null;
        }
    }

    protected void hideLoading() {
        Dialog dialog = loadingDialog;
        loadingDialog = null;
        if (dialog != null) {
            try {
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
            } catch (Exception ignored) {
                // Activity 已销毁时忽略
            }
        }
    }

    @Override
    protected void onDestroy() {
        hideLoading();
        super.onDestroy();
    }

    /**
     * 登录态失效处理：业务码 1004（或 HTTP 401）时清空本地登录态并跳回登录页，页面自行 finish。
     *
     * @return true 表示已处理（已跳转登录页），调用方无需再提示
     */
    protected boolean handleAuthError(ApiException e) {
        if (e != null && (e.getCode() == 1004 || e.isAuthError())) {
            session.clearAuth();
            ApiClient.get(this).invalidateMeta();
            UiUtil.toast(this, getString(R.string.session_expired));
            gotoLogin();
            return true;
        }
        return false;
    }

    /** 展示错误：登录过期则跳登录页，否则 Toast 提示 */
    protected void showError(ApiException e) {
        if (e == null) {
            return;
        }
        if (!handleAuthError(e)) {
            UiUtil.toast(this, e.getMessage());
        }
    }

    protected void gotoLogin() {
        Intent intent = new Intent(this, LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    /** 校验登录态，未登录直接回登录页 */
    protected boolean ensureLoggedIn() {
        if (session.isLoggedIn()) {
            return true;
        }
        gotoLogin();
        return false;
    }
}
