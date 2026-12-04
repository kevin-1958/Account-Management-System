package com.tanbo.account.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.tanbo.account.R;
import com.tanbo.account.model.LogEntry;
import com.tanbo.account.util.UiUtil;

import java.util.ArrayList;
import java.util.List;

/** 操作记录 / 新增账号记录列表 */
public class LogAdapter extends RecyclerView.Adapter<LogAdapter.LogViewHolder> {

    private final List<LogEntry> items = new ArrayList<>();

    public void setItems(List<LogEntry> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    public void appendItems(List<LogEntry> data) {
        if (data == null || data.isEmpty()) {
            return;
        }
        int start = items.size();
        items.addAll(data);
        notifyItemRangeInserted(start, data.size());
    }

    public List<LogEntry> getItems() {
        return items;
    }

    @NonNull
    @Override
    public LogViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_log, parent, false);
        return new LogViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull LogViewHolder holder, int position) {
        LogEntry entry = items.get(position);
        Context context = holder.itemView.getContext();

        holder.tvTime.setText(UiUtil.formatTime(entry.createdAt));

        String typeLabel;
        int typeColor;
        switch (entry.type == null ? "" : entry.type) {
            case "create":
                typeLabel = context.getString(R.string.logs_type_create);
                typeColor = ContextCompat.getColor(context, R.color.accent);
                break;
            case "update":
                typeLabel = context.getString(R.string.logs_type_update);
                typeColor = ContextCompat.getColor(context, R.color.primary);
                break;
            case "delete":
                typeLabel = context.getString(R.string.logs_type_delete);
                typeColor = ContextCompat.getColor(context, R.color.danger);
                break;
            case "handover":
                typeLabel = context.getString(R.string.logs_type_handover);
                typeColor = ContextCompat.getColor(context, R.color.warning);
                break;
            default:
                typeLabel = context.getString(R.string.logs_type_other);
                typeColor = ContextCompat.getColor(context, R.color.text_secondary);
                break;
        }
        holder.tvType.setText(typeLabel);
        holder.tvType.setTextColor(typeColor);
        holder.tvDetail.setText(entry.detail.isEmpty() ? entry.accountLabel : entry.detail);
        holder.tvOperator.setText(context.getString(R.string.logs_operator,
                entry.operator.isEmpty() ? "-" : entry.operator));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class LogViewHolder extends RecyclerView.ViewHolder {
        final TextView tvType;
        final TextView tvTime;
        final TextView tvDetail;
        final TextView tvOperator;

        LogViewHolder(@NonNull View itemView) {
            super(itemView);
            tvType = itemView.findViewById(R.id.tv_log_type);
            tvTime = itemView.findViewById(R.id.tv_log_time);
            tvDetail = itemView.findViewById(R.id.tv_log_detail);
            tvOperator = itemView.findViewById(R.id.tv_log_operator);
        }
    }
}
