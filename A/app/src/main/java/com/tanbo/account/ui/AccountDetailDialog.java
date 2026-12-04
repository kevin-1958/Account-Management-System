package com.tanbo.account.ui;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.tanbo.account.R;
import com.tanbo.account.model.Account;
import com.tanbo.account.model.Meta;
import com.tanbo.account.model.StatusDef;
import com.tanbo.account.util.ColorUtil;
import com.tanbo.account.util.UiUtil;

/**
 * 账号详情（只读）弹窗，主列表与账号记录页共用。
 * 按钮按需显示，最多三个：编辑 / 改状态 / 删除，外加关闭。
 */
public final class AccountDetailDialog {

    public static final int BTN_EDIT = 1;
    public static final int BTN_STATUS = 1 << 1;
    public static final int BTN_DELETE = 1 << 2;

    public interface Listener {
        void onEdit(Account account);

        void onStatusChange(Account account);

        void onDelete(Account account);
    }

    private AccountDetailDialog() {
    }

    /**
     * @param title  弹窗标题（null 使用「账号详情」）
     * @param buttons BTN_EDIT / BTN_STATUS / BTN_DELETE 的按位组合
     */
    public static Dialog show(Activity activity, Account account, Meta meta,
                              CharSequence title, int buttons, Listener listener) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_account_detail);

        TextView tvTitle = dialog.findViewById(R.id.tv_detail_title);
        if (tvTitle != null) {
            tvTitle.setText(title == null || title.length() == 0
                    ? activity.getString(R.string.account_detail_title) : title);
        }

        LinearLayout container = dialog.findViewById(R.id.detail_container);
        if (container != null) {
            fill(activity, container, account, meta);
        }

        Button edit = dialog.findViewById(R.id.btn_detail_edit);
        Button status = dialog.findViewById(R.id.btn_detail_status);
        Button delete = dialog.findViewById(R.id.btn_detail_delete);
        Button close = dialog.findViewById(R.id.btn_detail_close);

        if (edit != null) {
            edit.setVisibility((buttons & BTN_EDIT) != 0 ? View.VISIBLE : View.GONE);
            edit.setOnClickListener(v -> {
                dialog.dismiss();
                if (listener != null) {
                    listener.onEdit(account);
                }
            });
        }
        if (status != null) {
            status.setVisibility((buttons & BTN_STATUS) != 0 ? View.VISIBLE : View.GONE);
            status.setOnClickListener(v -> {
                dialog.dismiss();
                if (listener != null) {
                    listener.onStatusChange(account);
                }
            });
        }
        if (delete != null) {
            delete.setVisibility((buttons & BTN_DELETE) != 0 ? View.VISIBLE : View.GONE);
            delete.setOnClickListener(v -> {
                dialog.dismiss();
                if (listener != null) {
                    listener.onDelete(account);
                }
            });
        }
        if (close != null) {
            close.setOnClickListener(v -> dialog.dismiss());
        }

        // 内容较多时固定滚动区高度，避免弹窗超出屏幕
        ScrollView scroll = dialog.findViewById(R.id.sv_detail);
        if (scroll != null) {
            int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
            int maxHeight = Math.max(dp(activity, 200), (int) (screenHeight * 0.58f));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, maxHeight);
            params.topMargin = dp(activity, 10);
            scroll.setLayoutParams(params);
        }

        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            int width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.94f);
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        return dialog;
    }

    private static void fill(Activity activity, LinearLayout container, Account account, Meta meta) {
        if (account == null) {
            addValue(activity, container, activity.getString(R.string.account_not_found));
            return;
        }
        int primary = activity.getColor(R.color.text_primary);
        int hint = activity.getColor(R.color.text_hint);
        int warning = activity.getColor(R.color.warning);
        boolean first = true;

        first = addSimpleRow(activity, container, R.string.field_card_no,
                dash(activity, account.cardNo), primary, first);
        first = addSimpleRow(activity, container, R.string.field_owner_name,
                dash(activity, account.ownerDisplay()), primary, first);
        first = addSimpleRow(activity, container, R.string.field_source,
                dash(activity, account.source), primary, first);
        first = addSimpleRow(activity, container, R.string.field_location,
                dash(activity, account.location), primary, first);

        // 抖音实名（可能带「需更换实名」）
        LinearLayout realNameValue = addRow(activity, container,
                activity.getString(R.string.field_real_name), first);
        first = false;
        realNameValue.addView(text(activity, dash(activity, account.realName), primary, 15));
        if (account.realNameNeedChange) {
            TextView flag = text(activity, activity.getString(R.string.detail_need_change),
                    warning, 12);
            LinearLayout.LayoutParams flagParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            flagParams.topMargin = dp(activity, 2);
            flag.setBackgroundResource(R.drawable.bg_badge_warning);
            flag.setPadding(dp(activity, 5), dp(activity, 1), dp(activity, 5), dp(activity, 1));
            realNameValue.addView(flag, flagParams);
        }

        first = addSimpleRow(activity, container, R.string.field_douyin_name,
                dash(activity, account.douyinName), primary, first);
        first = addSimpleRow(activity, container, R.string.field_uid,
                dash(activity, account.uid), primary, first);
        first = addSimpleRow(activity, container, R.string.field_douyin_id,
                dash(activity, account.douyinId), primary, first);
        first = addSimpleRow(activity, container, R.string.field_guild,
                dash(activity, account.guild), primary, first);

        // 账号状态（已注销时补充剩余小时与注销日期）
        StatusDef statusDef = meta == null ? null : meta.findStatus(account.status);
        String statusLabel;
        int statusColor;
        if (statusDef != null) {
            statusLabel = statusDef.label;
            statusColor = ColorUtil.ink(ColorUtil.parseStatus(statusDef.color));
        } else {
            statusLabel = account.status == null || account.status.isEmpty()
                    ? activity.getString(R.string.label_unknown) : account.status;
            statusColor = ColorUtil.ink(ColorUtil.DEFAULT_STATUS_COLOR);
        }
        LinearLayout statusValue = addRow(activity, container,
                activity.getString(R.string.field_status), first);
        first = false;
        statusValue.addView(text(activity, statusLabel, statusColor, 15));
        if (account.isDeleted()) {
            String extra = deletedExtra(activity, account);
            if (!extra.isEmpty()) {
                statusValue.addView(text(activity, extra, hint, 12));
            }
        }

        String team = account.team == null || account.team.isEmpty()
                ? activity.getString(R.string.label_no_team) : account.team;
        first = addSimpleRow(activity, container, R.string.field_team, team, primary, first);
        String host = account.host == null || account.host.isEmpty()
                ? activity.getString(R.string.team_leader_unset) : account.host;
        first = addSimpleRow(activity, container, R.string.field_host, host, primary, first);
        first = addSimpleRow(activity, container, R.string.field_remark,
                dash(activity, account.remark), primary, first);
        first = addSimpleRow(activity, container, R.string.field_created_at,
                dash(activity, UiUtil.formatTime(account.createdAt)), hint, first);
        addSimpleRow(activity, container, R.string.field_updated_at,
                dash(activity, UiUtil.formatTime(account.updatedAt)), hint, first);
    }

    /** 已注销：剩余 X 小时 · 注销于 yyyy-MM-dd（由 deadline - hours 反推） */
    public static String deletedExtra(Activity activity, Account account) {
        String date = account.deregisterDate();
        int remain = account.deregisterRemainHours();
        if (date.isEmpty()) {
            return remain >= 0
                    ? activity.getString(R.string.detail_deleted_remain, remain) : "";
        }
        if (remain < 0) {
            return activity.getString(R.string.detail_deleted_on, date);
        }
        if (remain == 0) {
            return activity.getString(R.string.detail_deleted_overdue_extra, date);
        }
        return activity.getString(R.string.detail_deleted_extra, remain, date);
    }

    private static boolean addSimpleRow(Activity activity, LinearLayout container, int labelRes,
                                        CharSequence value, int valueColor, boolean first) {
        LinearLayout valueContainer = addRow(activity, container,
                activity.getString(labelRes), first);
        valueContainer.addView(text(activity, value, valueColor, 15));
        return false;
    }

    private static void addValue(Activity activity, LinearLayout container, String value) {
        container.addView(text(activity, value, activity.getColor(R.color.text_secondary), 14));
    }

    /** 一行：左侧固定宽度标签 + 右侧纵向值容器 */
    private static LinearLayout addRow(Activity activity, LinearLayout container, String label,
                                       boolean first) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        if (!first) {
            rowParams.topMargin = dp(activity, 9);
        }
        row.setLayoutParams(rowParams);

        TextView labelView = new TextView(activity);
        labelView.setText(label);
        labelView.setTextSize(13);
        labelView.setTextColor(activity.getColor(R.color.text_secondary));
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                dp(activity, 82), LinearLayout.LayoutParams.WRAP_CONTENT);
        row.addView(labelView, labelParams);

        LinearLayout valueContainer = new LinearLayout(activity);
        valueContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(valueContainer, valueParams);

        container.addView(row);
        return valueContainer;
    }

    private static TextView text(Activity activity, CharSequence value, int color, int sizeSp) {
        TextView view = new TextView(activity);
        view.setText(value == null ? "" : value);
        view.setTextColor(color);
        view.setTextSize(sizeSp);
        view.setLineSpacing(dp(activity, 2), 1f);
        return view;
    }

    private static CharSequence dash(Activity activity, String value) {
        return value == null || value.isEmpty()
                ? activity.getString(R.string.value_none) : value;
    }

    private static int dp(Activity activity, int value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density + 0.5f);
    }
}
