package com.maxwai.nclientv3.adapters;

import android.annotation.SuppressLint;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.SearchActivity;
import com.maxwai.nclientv3.components.classes.History;
import com.maxwai.nclientv3.settings.Global;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.ViewHolder> {
    private final List<History> history;
    private final SearchActivity context;
    @Nullable
    private Runnable onCountChanged;

    public HistoryAdapter(SearchActivity context) {
        this.context = context;
        if (!Global.isKeepHistory()) {
            context.getSharedPreferences("History", 0).edit().clear().apply();
            history = new ArrayList<>();
        } else {
            history = History.setToList(
                context.getSharedPreferences("History", 0).getStringSet("history", new HashSet<>())
            );
        }
    }

    public void setOnCountChanged(@Nullable Runnable onCountChanged) {
        this.onCountChanged = onCountChanged;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.entry_history, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        int pos = holder.getBindingAdapterPosition();
        if (pos == RecyclerView.NO_POSITION || pos >= history.size()) return;
        String entry = history.get(pos).getValue();
        holder.text.setText(entry);
        holder.master.setOnClickListener(v -> context.setQuery(entry, true));
        holder.editButton.setOnClickListener(v -> context.setQuery(entry, false));
        holder.removeButton.setOnClickListener(v -> {
            int adapterPos = holder.getBindingAdapterPosition();
            if (adapterPos != RecyclerView.NO_POSITION) {
                removeHistory(adapterPos);
            }
        });
    }

    @Override
    public int getItemCount() {
        return history.size();
    }

    public void addHistory(String value) {
        if (!Global.isKeepHistory() || value == null || value.trim().isEmpty()) return;
        History item = new History(value.trim(), false);
        int pos = this.history.indexOf(item);
        if (pos >= 0) this.history.remove(pos);
        this.history.add(0, item);
        persist();
    }

    public void removeHistory(int pos) {
        if (pos < 0 || pos >= history.size()) return;
        history.remove(pos);
        persist();
        context.runOnUiThread(() -> {
            notifyItemRemoved(pos);
            notifyCountChanged();
        });
    }

    @SuppressLint("NotifyDataSetChanged")
    public void clearAll() {
        history.clear();
        context.getSharedPreferences("History", 0).edit().clear().apply();
        context.runOnUiThread(() -> {
            notifyDataSetChanged();
            notifyCountChanged();
        });
    }

    private void persist() {
        context.getSharedPreferences("History", 0)
            .edit()
            .putStringSet("history", History.listToSet(this.history))
            .apply();
    }

    private void notifyCountChanged() {
        if (onCountChanged != null) onCountChanged.run();
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final View master;
        final TextView text;
        final ImageButton editButton;
        final ImageButton removeButton;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            this.master = itemView.findViewById(R.id.master_layout);
            this.text = itemView.findViewById(R.id.text);
            this.editButton = itemView.findViewById(R.id.edit);
            this.removeButton = itemView.findViewById(R.id.remove);
        }
    }
}
