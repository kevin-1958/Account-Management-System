package com.tanbo.account.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.TextView;

import com.tanbo.account.R;
import com.tanbo.account.model.Team;

import java.util.ArrayList;
import java.util.List;

/** 团队管理弹窗的列表适配器：团队名 + 主持 + 「修改」按钮 */
public class TeamAdapter extends BaseAdapter {

    public interface Listener {
        void onEdit(Team team);
    }

    private final List<Team> items = new ArrayList<>();
    private final Listener listener;

    public TeamAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setItems(List<Team> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    public List<Team> getItems() {
        return items;
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Team getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_team, parent, false);
        }
        final Team team = items.get(position);
        TextView name = view.findViewById(R.id.tv_team_name);
        TextView leader = view.findViewById(R.id.tv_team_leader);
        Button edit = view.findViewById(R.id.btn_team_edit);

        name.setText(team.name);
        if (team.leader == null || team.leader.isEmpty()) {
            leader.setText(parent.getContext().getString(R.string.team_leader_display,
                    parent.getContext().getString(R.string.team_leader_unset)));
        } else {
            leader.setText(parent.getContext().getString(R.string.team_leader_display,
                    team.leader));
        }
        edit.setOnClickListener(v -> {
            if (listener != null) {
                listener.onEdit(team);
            }
        });
        return view;
    }
}
