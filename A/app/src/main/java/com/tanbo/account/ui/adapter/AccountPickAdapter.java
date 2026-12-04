package com.tanbo.account.ui.adapter;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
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

/** 交接页的账号多选列表 */
public class AccountPickAdapter extends RecyclerView.Adapter<AccountPickAdapter.PickViewHolder> {

    public interface Listener {
        void onSelectionChanged(int selectedCount);
    }

    private final List<Account> items = new ArrayList<>();
    private final Set<String> selectedIds = new LinkedHashSet<>();
    private final Listener listener;
    private Meta meta;

    public AccountPickAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setItems(List<Account> data, List<String> preselectedIds) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        selectedIds.clear();
        if (preselectedIds != null) {
            for (String id : preselectedIds) {
                if (id != null && !id.isEmpty()) {
                    selectedIds.add(id);
                }
            }
        }
        notifyDataSetChanged();
        notifySelection();
    }

    public void setMeta(Meta meta) {
        this.meta = meta;
        notifyDataSetChanged();
    }

    public List<String> getSelectedIds() {
        return new ArrayList<>(selectedIds);
    }

    public int getSelectedCount() {
        return selectedIds.size();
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
        notifySelection();
    }

    private void notifySelection() {
        if (listener != null) {
            listener.onSelectionChanged(selectedIds.size());
        }
    }

    @NonNull
    @Override
    public PickViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_account_pick, parent, false);
        return new PickViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull PickViewHolder holder, int position) {
        Account account = items.get(position);
        Context context = holder.itemView.getContext();

        holder.tvCardNo.setText(account.cardNo.isEmpty()
                ? context.getString(R.string.label_unknown) : account.cardNo);
        String owner = account.ownerDisplay().isEmpty() ? "" : " / " + account.ownerDisplay();
        holder.tvSub.setText((account.douyinName.isEmpty()
                ? context.getString(R.string.row_unknown_douyin) : account.douyinName) + owner);
        String team = account.team.isEmpty()
                ? context.getString(R.string.label_no_team) : account.team;
        String host = account.host.isEmpty()
                ? context.getString(R.string.row_no_host) : account.host;
        holder.tvTeam.setText(context.getString(R.string.row_team_host, team, host));
        holder.cbPick.setChecked(selectedIds.contains(account.id));

        StatusDef statusDef = meta == null ? null : meta.findStatus(account.status);
        int color = statusDef == null
                ? ColorUtil.DEFAULT_STATUS_COLOR : ColorUtil.parseStatus(statusDef.color);
        Drawable background = holder.viewDot.getBackground();
        if (background instanceof GradientDrawable) {
            GradientDrawable drawable = (GradientDrawable) background.mutate();
            drawable.setColor(color);
        }

        holder.itemView.setOnClickListener(v -> toggle(account, holder.getBindingAdapterPosition()));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class PickViewHolder extends RecyclerView.ViewHolder {
        final CheckBox cbPick;
        final TextView tvCardNo;
        final TextView tvSub;
        final TextView tvTeam;
        final View viewDot;

        PickViewHolder(@NonNull View itemView) {
            super(itemView);
            cbPick = itemView.findViewById(R.id.cb_pick);
            tvCardNo = itemView.findViewById(R.id.tv_pick_card_no);
            tvSub = itemView.findViewById(R.id.tv_pick_sub);
            tvTeam = itemView.findViewById(R.id.tv_pick_team);
            viewDot = itemView.findViewById(R.id.view_pick_dot);
        }
    }
}
