package com.maxwai.nclientv3.adapters;

import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.JsonWriter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Filter;
import android.widget.Filterable;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.TagFilterActivity;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.settings.TagV2;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import java.io.IOException;
import java.io.StringWriter;
import java.util.Locale;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class TagsAdapter extends RecyclerView.Adapter<TagsAdapter.ViewHolder> implements Filterable {
    public interface CountListener {
        void onCountChanged(int count);
    }

    @NonNull
    private final TagFilterActivity context;
    private final boolean logged = Login.isLogged();
    private final TagType type;
    private final TagMode tagMode;
    private String lastQuery = null;
    private Cursor cursor = null;
    @Nullable
    private CountListener countListener;

    public TagsAdapter(@NonNull TagFilterActivity cont, String query, boolean online) {
        this.context = cont;
        this.type = null;
        this.tagMode = online ? TagMode.ONLINE : TagMode.OFFLINE;
        getFilter().filter(query);
    }

    public TagsAdapter(@NonNull TagFilterActivity cont, String query, TagType type) {
        this.context = cont;
        this.type = type;
        this.tagMode = TagMode.TYPE;
        getFilter().filter(query);
    }

    public void setCountListener(@Nullable CountListener listener) {
        this.countListener = listener;
    }

    public void close() {
        if (cursor != null) {
            cursor.close();
            cursor = null;
        }
    }

    @Override
    public Filter getFilter() {
        return new Filter() {
            @Override
            protected FilterResults performFiltering(CharSequence constraint) {
                FilterResults results = new FilterResults();
                if (constraint == null) constraint = "";

                lastQuery = constraint.toString();
                Cursor tags = Queries.TagTable.getFilterCursor(lastQuery, type, tagMode == TagMode.ONLINE, TagV2.isSortedByName());
                results.count = tags.getCount();
                results.values = tags;

                LogUtility.d(results.count + "," + results.values);
                return results;
            }

            @Override
            protected void publishResults(CharSequence constraint, FilterResults results) {
                if (results.count == -1) return;
                Cursor newCursor = (Cursor) results.values;
                int oldCount = getItemCount();
                int newCount = results.count;
                if (cursor != null) cursor.close();
                cursor = newCursor;
                if (newCount > oldCount) notifyItemRangeInserted(oldCount, newCount - oldCount);
                else if (newCount < oldCount) notifyItemRangeRemoved(newCount, oldCount - newCount);
                if (Math.min(newCount, oldCount) > 0) {
                    notifyItemRangeChanged(0, Math.min(newCount, oldCount));
                }
                if (countListener != null) {
                    countListener.onCountChanged(newCount);
                }
            }
        };
    }

    @NonNull
    @Override
    public TagsAdapter.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new TagsAdapter.ViewHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.entry_tag_layout, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull final TagsAdapter.ViewHolder holder, int position) {
        if (cursor == null || !cursor.moveToPosition(position)) return;
        final Tag ent = Queries.TagTable.cursorToTag(cursor);
        holder.title.setText(ent.getName());
        holder.count.setText(formatTagCount(ent.getCount()));
        FluentMotion.attachPressScale(holder.card, 0.97f);

        TagStatus effectiveStatus = tagMode == TagMode.ONLINE ? TagStatus.AVOIDED : ent.getStatus();
        applyVisualState(holder, effectiveStatus, logged && Login.isOnlineTags(ent));

        holder.card.setOnClickListener(v -> {
            switch (tagMode) {
                case OFFLINE:
                case TYPE:
                    if (TagV2.maxTagReached() && ent.getStatus() == TagStatus.DEFAULT) {
                        context.runOnUiThread(() -> Toast.makeText(
                            context, context.getString(R.string.tags_max_reached, TagV2.MAXTAGS), Toast.LENGTH_LONG).show());
                    } else {
                        TagV2.updateStatus(ent);
                        applyVisualState(holder, ent.getStatus(), logged && Login.isOnlineTags(ent));
                    }
                    break;
                case ONLINE:
                    try {
                        onlineTagUpdate(ent, !Login.isOnlineTags(ent));
                    } catch (IOException e) {
                        LogUtility.e("Error setting tag", e);
                    }
                    break;
            }
        });
        if (tagMode != TagMode.ONLINE && logged) {
            holder.card.setOnLongClickListener(view -> {
                if (!Login.isOnlineTags(ent)) showBlacklistDialog(ent);
                else Toast.makeText(context, R.string.tag_already_in_blacklist, Toast.LENGTH_SHORT).show();
                return true;
            });
        } else {
            holder.card.setOnLongClickListener(null);
        }
    }

    @Override
    public int getItemCount() {
        return cursor == null ? 0 : cursor.getCount();
    }

    private void showBlacklistDialog(@NonNull final Tag tag) {
        FluentDialogs.showConfirmSheet(
            context,
            R.drawable.ic_star_border,
            R.string.add_to_online_blacklist,
            context.getString(R.string.meta_tags_blacklist_msg, tag.getName()),
            null,
            R.string.yes,
            true,
            () -> {
                try {
                    onlineTagUpdate(tag, true);
                } catch (IOException e) {
                    LogUtility.w("Error adding to online blacklist", e);
                    Toast.makeText(context, R.string.online_blacklist_add_error, Toast.LENGTH_SHORT).show();
                }
            }
        );
    }

    private void onlineTagUpdate(@NonNull final Tag tag, final boolean add) throws IOException {
        if (!Login.isLogged()) return;
        StringWriter sw = new StringWriter();
        JsonWriter jw = new JsonWriter(sw);
        jw.beginObject().name("added").beginArray();
        if (add) jw.value(tag.getId());
        jw.endArray().name("removed").beginArray();
        if (!add) jw.value(tag.getId());
        jw.endArray().endObject();

        final String url = Utility.getApiBaseUrl() + "blacklist";
        final RequestBody ss = RequestBody.create(sw.toString(), MediaType.get("application/json"));
        Global.getClient(context)
            .newCall(new Request.Builder().url(url).post(ss).build())
            .enqueue(new Callback() {
                @Override
                public void onFailure(@NonNull Call call, @NonNull IOException e) {
                }

                @Override
                public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                    try (response) {
                        ResponseBody body = response.body();
                        if (body != null && body.string().contains("true")) {
                            if (add) Login.addOnlineTag(tag);
                            else Login.removeOnlineTag(tag);
                            context.runOnUiThread(() -> addItem());
                        }
                    }
                }
            });
    }

    private void applyVisualState(@NonNull ViewHolder holder, @NonNull TagStatus status, boolean onlineBlacklisted) {
        int accent = ThemeHelper.resolveColor(context, androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        int danger = ThemeHelper.resolveColor(context, R.attr.metaDanger, context.getColor(R.color.meta_danger));
        int surface = ThemeHelper.resolveColor(context, R.attr.metaSurface, context.getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(context, R.attr.metaBorder, context.getColor(R.color.meta_border));
        int textPrimary = ThemeHelper.resolveColor(context, R.attr.metaTextPrimary, context.getColor(R.color.meta_text_primary));
        boolean dark = ThemeHelper.isDarkThemeActive(context);

        switch (status) {
            case ACCEPTED:
                holder.card.setCardBackgroundColor(ColorUtils.compositeColors(
                    ColorUtils.setAlphaComponent(accent, dark ? 42 : 24), surface));
                holder.card.setStrokeColor(accent);
                holder.card.setStrokeWidth(Math.max(2, ThemeHelper.dp(context, 1)));
                holder.imgView.setVisibility(View.VISIBLE);
                holder.imgView.setImageResource(R.drawable.ic_check);
                holder.imgView.setImageTintList(ColorStateList.valueOf(accent));
                holder.title.setTextColor(accent);
                holder.title.setTypeface(null, Typeface.BOLD);
                holder.title.setPaintFlags(holder.title.getPaintFlags() & (~Paint.STRIKE_THRU_TEXT_FLAG));
                break;
            case AVOIDED:
                holder.card.setCardBackgroundColor(ColorUtils.compositeColors(
                    ColorUtils.setAlphaComponent(danger, dark ? 44 : 26), surface));
                holder.card.setStrokeColor(danger);
                holder.card.setStrokeWidth(Math.max(2, ThemeHelper.dp(context, 1)));
                holder.imgView.setVisibility(View.VISIBLE);
                holder.imgView.setImageResource(R.drawable.ic_close);
                holder.imgView.setImageTintList(ColorStateList.valueOf(danger));
                holder.title.setTextColor(danger);
                holder.title.setTypeface(null, Typeface.NORMAL);
                holder.title.setPaintFlags(holder.title.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
                break;
            case DEFAULT:
            default:
                holder.card.setCardBackgroundColor(surface);
                holder.card.setStrokeColor(onlineBlacklisted ? ColorUtils.setAlphaComponent(danger, 140) : border);
                holder.card.setStrokeWidth(ThemeHelper.dp(context, 1));
                if (onlineBlacklisted) {
                    holder.imgView.setVisibility(View.VISIBLE);
                    holder.imgView.setImageResource(R.drawable.ic_star_border);
                    holder.imgView.setImageTintList(ColorStateList.valueOf(danger));
                } else {
                    holder.imgView.setVisibility(View.GONE);
                    holder.imgView.setImageDrawable(null);
                }
                holder.title.setTextColor(textPrimary);
                holder.title.setTypeface(null, Typeface.NORMAL);
                holder.title.setPaintFlags(holder.title.getPaintFlags() & (~Paint.STRIKE_THRU_TEXT_FLAG));
                break;
        }
    }

    @NonNull
    static String formatTagCount(int count) {
        if (count >= 100000) {
            return String.format(Locale.US, "%dK", count / 1000);
        }
        if (count >= 1000) {
            return String.format(Locale.US, "%.1fK", count / 1000f);
        }
        return String.format(Locale.US, "%d", count);
    }

    public void addItem() {
        getFilter().filter(lastQuery);
    }

    private enum TagMode {ONLINE, OFFLINE, TYPE}

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView imgView;
        final TextView title;
        final TextView count;
        final MaterialCardView card;

        ViewHolder(View v) {
            super(v);
            imgView = v.findViewById(R.id.image);
            title = v.findViewById(R.id.title);
            count = v.findViewById(R.id.count);
            card = v.findViewById(R.id.master_layout);
        }
    }
}
