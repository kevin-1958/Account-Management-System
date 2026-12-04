package com.tanbo.account.ui.adapter;

import android.content.Context;
import android.graphics.Paint;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.TextView;

import com.tanbo.account.R;
import com.tanbo.account.model.Todo;

import java.util.ArrayList;
import java.util.List;

/**
 * 待办栏设置弹窗的列表适配器：勾选框切换完成状态、每行「删除」按钮、长按行也可删除。
 * 只负责展示与事件转发，网络请求由 MainActivity 处理。
 */
public class TodoSettingsAdapter extends BaseAdapter {

    public interface Listener {
        /** 勾选框变化：done=true 标记完成，false 恢复待办 */
        void onToggle(Todo todo, boolean done);

        /** 删除（实现方需二次确认） */
        void onDelete(Todo todo);
    }

    private final Context context;
    private final Listener listener;
    private final List<Todo> items = new ArrayList<>();

    public TodoSettingsAdapter(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    public void setItems(List<Todo> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    public void remove(Todo todo) {
        if (items.remove(todo)) {
            notifyDataSetChanged();
        }
    }

    /** 定位某条待办所在行，找不到返回 -1 */
    public int indexOf(String id) {
        if (id == null || id.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < items.size(); i++) {
            if (id.equals(items.get(i).id)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Todo getItem(int position) {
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
            view = LayoutInflater.from(context)
                    .inflate(R.layout.item_todo_settings, parent, false);
        }
        final Todo todo = items.get(position);
        CheckBox checkBox = view.findViewById(R.id.cb_todo_done);
        TextView title = view.findViewById(R.id.tv_todo_row_title);
        TextView sub = view.findViewById(R.id.tv_todo_row_sub);
        Button delete = view.findViewById(R.id.btn_todo_delete);

        boolean done = todo.isDone();
        String team = todo.team == null || todo.team.isEmpty()
                ? context.getString(R.string.label_no_team) : todo.team;
        title.setText(context.getString(R.string.todo_row_title, team, todo.count));

        int flags = title.getPaintFlags();
        if (done) {
            title.setPaintFlags(flags | Paint.STRIKE_THRU_TEXT_FLAG);
            title.setTextColor(context.getColor(R.color.text_hint));
        } else {
            title.setPaintFlags(flags & ~Paint.STRIKE_THRU_TEXT_FLAG);
            title.setTextColor(context.getColor(R.color.text_primary));
        }
        sub.setText(buildSub(todo));
        view.setAlpha(done ? 0.75f : 1f);

        // 复用时先清空监听，避免绑定过程触发回调
        checkBox.setOnCheckedChangeListener(null);
        checkBox.setChecked(done);
        checkBox.setOnCheckedChangeListener((buttonView, isChecked) ->
                listener.onToggle(todo, isChecked));

        delete.setOnClickListener(v -> listener.onDelete(todo));
        view.setOnClickListener(v -> checkBox.toggle());
        view.setOnLongClickListener(v -> {
            listener.onDelete(todo);
            return true;
        });
        return view;
    }

    /** 需要日期 2026-12-10 · 备注 · admin 已完成 */
    private String buildSub(Todo todo) {
        StringBuilder sb = new StringBuilder(
                context.getString(R.string.todo_need_date, todo.needDate));
        if (todo.note != null && !todo.note.isEmpty()) {
            sb.append(" · ").append(todo.note);
        }
        if (todo.isDone() && todo.completedBy != null && !todo.completedBy.isEmpty()) {
            sb.append(" · ").append(
                    context.getString(R.string.todo_completed_by, todo.completedBy));
        }
        return sb.toString();
    }
}
