package com.tanbo.account.ui.adapter;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.tanbo.account.R;
import com.tanbo.account.model.Account;
import com.tanbo.account.model.Meta;
import com.tanbo.account.model.StatusDef;
import com.tanbo.account.util.ColorUtil;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 主列表适配器：序号、手机卡号、机主姓名、状态色点+文字、抖音名、团队/主持。
 * 支持长按进入多选模式，多选状态下点击切换选中。
 * 列表顺序完全按服务端返回顺序展示，不做本地重排。
 */
public class AccountAdapter extends RecyclerView.Adapter<AccountAdapter.AccountViewHolder> {

    public interface Listener {
        /** 单击（非多选模式） */
        void onItemClick(Account account);

        /** 长按进入多选模式后回调 */
        void onSelectionChanged(int selectedCount, boolean selectMode);
    }

    private final List<Account> items = new ArrayList<>();
    private final Set<String> selectedIds = new LinkedHashSet<>();
    private final Listener listener;

    private Meta meta;
    private boolean selectMode;

    public AccountAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setItems(List<Account> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        selectedIds.clear();
        boolean wasSelectMode = selectMode;
        selectMode = false;
        notifyDataSetChanged();
        if (wasSelectMode) {
            notifySelection();
        }
    }

    public void appendItems(List<Account> data) {
        if (data == null || data.isEmpty()) {
            return;
        }
        int start = items.size();
        items.addAll(data);
        notifyItemRangeInserted(start, data.size());
    }

    public void setMeta(Meta meta) {
        this.meta = meta;
        notifyDataSetChanged();
    }

    public List<Account> getItems() {
        return items;
    }

    public boolean isSelectMode() {
        return selectMode;
    }

    public int getSelectedCount() {
        return selectedIds.size();
    }

    public List<String> getSelectedIds() {
        return new ArrayList<>(selectedIds);
    }

    /** 进入多选模式，可带上触发长按的账号 id */
    public void enterSelectMode(String firstId) {
        selectMode = true;
        selectedIds.clear();
        if (firstId != null && !firstId.isEmpty()) {
            selectedIds.add(firstId);
        }
        notifyDataSetChanged();
        notifySelection();
    }

    public void exitSelectMode() {
        selectMode = false;
        selectedIds.clear();
        notifyDataSetChanged();
        notifySelection();
    }

    private void toggle(Account account, int position) {
        if (account == null) {
            return;
        }
        if (selectedIds.contains(account.id)) {
            selectedIds.remove(account.id);
        } else {
            selectedIds.add(account.id);
        }
        if (position >= 0 && position < items.size()) {
            notifyItemChanged(position);
        }
        if (selectedIds.isEmpty()) {
            selectMode = false;
            notifyDataSetChanged();
        }
        notifySelection();
    }

    private void notifySelection() {
        if (listener != null) {
            listener.onSelectionChanged(selectedIds.size(), selectMode);
        }
    }

    @NonNull
    @Override
    public AccountViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_account, parent, false);
        return new AccountViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull AccountViewHolder holder, int position) {
        Account account = items.get(position);
        Context context = holder.itemView.getContext();

        holder.tvIndex.setText(String.valueOf(position + 1));
        holder.tvCardNo.setText(account.cardNo.isEmpty()
                ? context.getString(R.string.label_unknown) : account.cardNo);
        holder.tvOwner.setText(account.ownerDisplay());
        holder.tvDouyin.setText(account.douyinName.isEmpty()
                ? context.getString(R.string.row_unknown_douyin) : account.douyinName);

        // 次要信息：抖音实名 · UID · 抖音号（空值用 —）
        holder.tvRealInfo.setText(context.getString(R.string.row_real_info,
                emptyToDash(context, account.realName),
                emptyToDash(context, account.uid),
                emptyToDash(context, account.douyinId)));
        holder.tvNeedChange.setVisibility(account.realNameNeedChange
                ? View.VISIBLE : View.GONE);
        String deregDate = account.isDeleted() ? account.deregisterDate() : "";
        if (deregDate.isEmpty()) {
            holder.tvDereg.setVisibility(View.GONE);
        } else {
            holder.tvDereg.setVisibility(View.VISIBLE);
            holder.tvDereg.setText(context.getString(R.string.row_dereg_on, deregDate));
        }

        String teamLabel = account.team.isEmpty()
                ? context.getString(R.string.label_no_team) : account.team;
        String hostLabel = account.host.isEmpty()
                ? context.getString(R.string.row_no_host) : account.host;
        holder.tvTeamHost.setText(context.getString(R.string.row_team_host, teamLabel, hostLabel));

        StatusDef statusDef = meta == null ? null : meta.findStatus(account.status);
        String statusLabel;
        int statusColor;
        if (statusDef != null) {
            statusLabel = statusDef.label;
            statusColor = ColorUtil.parseStatus(statusDef.color);
        } else {
            statusLabel = account.status.isEmpty()
                    ? context.getString(R.string.label_unknown) : account.status;
            statusColor = ColorUtil.DEFAULT_STATUS_COLOR;
        }
        holder.tvStatus.setText(statusLabel);
        holder.tvStatus.setTextColor(ColorUtil.ink(statusColor));
        applyDotColor(holder.viewDot, statusColor);

        boolean selected = selectMode && selectedIds.contains(account.id);
        holder.itemView.setBackgroundResource(selected
                ? R.drawable.bg_row_selected : R.drawable.bg_row);
        holder.tvArrow.setVisibility(selectMode ? View.GONE : View.VISIBLE);

        holder.itemView.setOnClickListener(v -> {
            if (selectMode) {
                toggle(account, holder.getBindingAdapterPosition());
            } else if (listener != null) {
                listener.onItemClick(account);
            }
        });
        holder.itemView.setOnLongClickListener(v -> {
            if (!selectMode) {
                enterSelectMode(account.id);
            }
            return true;
        });
    }

    private void applyDotColor(View view, int color) {
        if (view == null) {
            return;
        }
        Drawable background = view.getBackground();
        if (background instanceof GradientDrawable) {
            GradientDrawable drawable = (GradientDrawable) background.mutate();
            drawable.setColor(color);
        }
    }

    private static String emptyToDash(Context context, String value) {
        return value == null || value.isEmpty()
                ? context.getString(R.string.value_none) : value;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class AccountViewHolder extends RecyclerView.ViewHolder {
        final TextView tvIndex;
        final TextView tvCardNo;
        final TextView tvOwner;
        final TextView tvDouyin;
        final TextView tvRealInfo;
        final TextView tvNeedChange;
        final TextView tvDereg;
        final TextView tvTeamHost;
        final TextView tvStatus;
        final TextView tvArrow;
        final View viewDot;

        AccountViewHolder(@NonNull View itemView) {
            super(itemView);
            tvIndex = itemView.findViewById(R.id.tv_index);
            tvCardNo = itemView.findViewById(R.id.tv_card_no);
            tvOwner = itemView.findViewById(R.id.tv_owner);
            tvDouyin = itemView.findViewById(R.id.tv_douyin);
            tvRealInfo = itemView.findViewById(R.id.tv_real_info);
            tvNeedChange = itemView.findViewById(R.id.tv_need_change);
            tvDereg = itemView.findViewById(R.id.tv_dereg);
            tvTeamHost = itemView.findViewById(R.id.tv_team_host);
            tvStatus = itemView.findViewById(R.id.tv_status);
            tvArrow = itemView.findViewById(R.id.tv_arrow);
            viewDot = itemView.findViewById(R.id.view_dot);
        }
    }
}
