package com.tanbo.account.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.tanbo.account.R;
import com.tanbo.account.model.AcctRecord;
import com.tanbo.account.model.Meta;
import com.tanbo.account.model.StatusDef;
import com.tanbo.account.util.ColorUtil;
import com.tanbo.account.util.UiUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 账号记录（新增 / 注销）列表适配器：日期、手机卡号、号卡实名人、抖音实名、账号状态。
 */
public class RecordAdapter extends RecyclerView.Adapter<RecordAdapter.RecordViewHolder> {

    public interface Listener {
        void onRecordClick(AcctRecord record);
    }

    private final List<AcctRecord> items = new ArrayList<>();
    private final Listener listener;
    private Meta meta;

    public RecordAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setItems(List<AcctRecord> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    public void appendItems(List<AcctRecord> data) {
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

    public List<AcctRecord> getItems() {
        return items;
    }

    @NonNull
    @Override
    public RecordViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_record, parent, false);
        return new RecordViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull RecordViewHolder holder, int position) {
        AcctRecord record = items.get(position);
        Context context = holder.itemView.getContext();
        String date = UiUtil.formatServerDate(record.date);

        holder.tvDate.setText(date);
        holder.tvCard.setText(record.account.cardNo.isEmpty()
                ? context.getString(R.string.label_unknown) : record.account.cardNo);
        holder.tvOwner.setText(record.account.ownerName.isEmpty()
                ? context.getString(R.string.value_none) : record.account.ownerDisplay());
        holder.tvReal.setText(context.getString(R.string.record_real_display,
                record.account.realName.isEmpty()
                        ? context.getString(R.string.value_none) : record.account.realName));

        StatusDef statusDef = meta == null ? null : meta.findStatus(record.account.status);
        if (statusDef != null) {
            holder.tvStatus.setText(statusDef.label);
            holder.tvStatus.setTextColor(ColorUtil.ink(ColorUtil.parseStatus(statusDef.color)));
        } else {
            holder.tvStatus.setText(record.account.status == null
                    || record.account.status.isEmpty()
                    ? context.getString(R.string.label_unknown) : record.account.status);
            holder.tvStatus.setTextColor(ColorUtil.ink(ColorUtil.DEFAULT_STATUS_COLOR));
        }

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onRecordClick(record);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class RecordViewHolder extends RecyclerView.ViewHolder {
        final TextView tvDate;
        final TextView tvCard;
        final TextView tvOwner;
        final TextView tvReal;
        final TextView tvStatus;

        RecordViewHolder(@NonNull View itemView) {
            super(itemView);
            tvDate = itemView.findViewById(R.id.tv_record_date);
            tvCard = itemView.findViewById(R.id.tv_record_card);
            tvOwner = itemView.findViewById(R.id.tv_record_owner);
            tvReal = itemView.findViewById(R.id.tv_record_real);
            tvStatus = itemView.findViewById(R.id.tv_record_status);
        }
    }
}
