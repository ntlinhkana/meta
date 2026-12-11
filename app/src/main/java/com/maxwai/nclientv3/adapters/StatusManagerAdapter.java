package com.maxwai.nclientv3.adapters;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.components.status.Status;
import com.maxwai.nclientv3.components.status.StatusManager;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import yuku.ambilwarna.AmbilWarnaDialog;

public class StatusManagerAdapter extends RecyclerView.Adapter<StatusManagerAdapter.ViewHolder> {
    public interface CountListener {
        void onCountChanged(int count);
    }

    private final List<Status> statusList;
    private final Map<String, Integer> statusCounts = new HashMap<>();
    private final Activity activity;
    private int newColor;
    @Nullable
    private CountListener countListener;

    public StatusManagerAdapter(Activity activity) {
        statusList = StatusManager.toList();
        this.activity = activity;
        refreshCounts();
    }

    public void setCountListener(@Nullable CountListener listener) {
        this.countListener = listener;
    }

    public void openCreateDialog() {
        updateStatus(null);
    }

    private void refreshCounts() {
        statusCounts.clear();
        for (Status s : statusList) {
            statusCounts.put(s.name, Queries.StatusMangaTable.getCountPerStatus(s.name));
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(activity).inflate(R.layout.entry_status, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        int adapterPos = holder.getBindingAdapterPosition();
        if (adapterPos == RecyclerView.NO_POSITION || adapterPos >= statusList.size()) return;
        Status status = statusList.get(adapterPos);
        holder.name.setText(status.name);

        Integer countVal = statusCounts.get(status.name);
        int count = countVal != null ? countVal : 0;
        holder.count.setText(activity.getString(R.string.meta_status_count_items, count));

        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(status.opaqueColor());
        dot.setStroke(ThemeHelper.dp(activity, 1),
            ThemeHelper.resolveColor(activity, R.attr.metaBorderStrong, activity.getColor(R.color.meta_border_strong)));
        holder.color.setBackground(dot);

        FluentMotion.attachPressScale(holder.master, 0.98f);
        View.OnClickListener editClick = v -> updateStatus(status);
        holder.master.setOnClickListener(editClick);
        holder.edit.setOnClickListener(editClick);
        holder.cancel.setOnClickListener(v -> confirmDelete(status));
    }

    private void confirmDelete(@NonNull Status status) {
        FluentDialogs.showConfirmSheet(
            activity,
            R.drawable.ic_delete,
            R.string.meta_status_delete_title,
            activity.getString(R.string.meta_status_delete_msg, status.name),
            null,
            R.string.delete,
            true,
            () -> {
                int idx = statusList.indexOf(status);
                if (idx < 0) return;
                StatusManager.remove(status);
                statusList.remove(idx);
                statusCounts.remove(status.name);
                notifyItemRemoved(idx);
                if (countListener != null) countListener.onCountChanged(statusList.size());
            }
        );
    }

    @Override
    public int getItemCount() {
        return statusList.size();
    }

    private void updateStatus(@Nullable Status status) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity);
        LinearLayout layout = (LinearLayout) View.inflate(activity, R.layout.dialog_add_status, null);
        EditText name = layout.findViewById(R.id.name);
        Button btnColor = layout.findViewById(R.id.color);
        LinearLayout swatchRow = layout.findViewById(R.id.status_swatch_row);
        int color = status == null ? FluentDialogs.CURATED_STATUS_SWATCHES[0] : status.opaqueColor();
        newColor = color;
        btnColor.setBackgroundColor(color);
        name.setText(status == null ? "" : status.name);
        FluentDialogs.populateColorSwatches(activity, swatchRow, newColor, chosen -> {
            newColor = chosen;
            btnColor.setBackgroundColor(chosen);
        });
        btnColor.setOnClickListener(v -> new AmbilWarnaDialog(activity, newColor, false, new AmbilWarnaDialog.OnAmbilWarnaListener() {
            @Override
            public void onCancel(AmbilWarnaDialog dialog) {
            }

            @Override
            public void onOk(AmbilWarnaDialog dialog, int picked) {
                if (picked == Color.WHITE || picked == Color.BLACK) {
                    Toast.makeText(activity, R.string.invalid_color_selected, Toast.LENGTH_SHORT).show();
                    return;
                }
                newColor = picked;
                btnColor.setBackgroundColor(picked);
                FluentDialogs.populateColorSwatches(activity, swatchRow, picked, chosen -> {
                    newColor = chosen;
                    btnColor.setBackgroundColor(chosen);
                });
            }
        }).show());
        builder.setView(layout);
        builder.setTitle(status == null ? R.string.create_new_status : R.string.update_status);
        builder.setPositiveButton(R.string.ok, (dialog, which) -> {
            String newName = name.getText().toString().trim();
            if (newName.length() < 2) {
                Toast.makeText(activity, R.string.name_too_short, Toast.LENGTH_SHORT).show();
                return;
            }
            if (StatusManager.getByName(newName) != null && (status == null || !newName.equals(status.name))) {
                Toast.makeText(activity, R.string.duplicated_name, Toast.LENGTH_SHORT).show();
                return;
            }
            Status newStatus = StatusManager.updateStatus(status, newName, newColor);
            if (status == null) {
                statusList.add(newStatus);
                statusList.sort((o1, o2) -> o1.name.compareToIgnoreCase(o2.name));
                statusCounts.put(newStatus.name, Queries.StatusMangaTable.getCountPerStatus(newStatus.name));
                int index = statusList.indexOf(newStatus);
                notifyItemInserted(index);
                if (countListener != null) countListener.onCountChanged(statusList.size());
            } else {
                int oldIndex = statusList.indexOf(status);
                if (oldIndex >= 0) {
                    statusCounts.remove(status.name);
                    statusList.set(oldIndex, newStatus);
                    statusList.sort((o1, o2) -> o1.name.compareToIgnoreCase(o2.name));
                    statusCounts.put(newStatus.name, Queries.StatusMangaTable.getCountPerStatus(newStatus.name));
                    int newIndex = statusList.indexOf(newStatus);
                    notifyItemMoved(oldIndex, newIndex);
                    notifyItemChanged(newIndex);
                }
            }
        });
        builder.setNegativeButton(R.string.cancel, null);
        builder.show();
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final MaterialCardView master;
        final View color;
        final ImageButton edit;
        final ImageButton cancel;
        final TextView name;
        final TextView count;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.name);
            count = itemView.findViewById(R.id.status_count);
            edit = itemView.findViewById(R.id.editButton);
            cancel = itemView.findViewById(R.id.cancelButton);
            color = itemView.findViewById(R.id.color);
            master = itemView.findViewById(R.id.master_layout);
        }
    }
}
