package com.maxwai.nclientv3.adapters;

import android.annotation.SuppressLint;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.JsonWriter;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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
import com.maxwai.nclientv3.utility.TagFilterPolicy;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import java.io.IOException;
import java.io.StringWriter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class TagsAdapter extends RecyclerView.Adapter<TagsAdapter.ViewHolder> {

    public interface CountListener {
        void onCountChanged(int count);
    }

    public interface StatusMutationListener {
        int onTagStatusMutated(@NonNull TagStatus previousStatus, @NonNull TagStatus nextStatus);
    }

    private static final ExecutorService QUERY_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "meta-tag-query");
        thread.setDaemon(true);
        return thread;
    });

    @NonNull
    private final TagFilterActivity context;
    private final boolean logged = Login.isLogged();
    @Nullable
    private final TagType type;
    private final TagMode tagMode;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger queryGeneration = new AtomicInteger(0);
    private final SparseArray<TagStatus> localStatusOverrides = new SparseArray<>();

    private final int accentColor;
    private final int dangerColor;
    private final int surfaceColor;
    private final int borderColor;
    private final int textPrimaryColor;
    private final int acceptedCardBg;
    private final int avoidedCardBg;
    private final int onlineBorderColor;
    private final int activeStrokePx;
    private final int defaultStrokePx;
    private final ColorStateList accentTint;
    private final ColorStateList dangerTint;

    @Nullable
    private Cursor cursor;
    private int colId = -1;
    private int colName = -1;
    private int colCount = -1;
    private int colType = -1;
    private int colStatus = -1;

    @Nullable
    private TagFilterPolicy.QuerySignature lastLoadedSignature;
    @Nullable
    private TagFilterPolicy.QuerySignature lastScheduledSignature;
    @Nullable
    private Runnable pendingQueryTask;
    private volatile boolean closed = false;

    @Nullable
    private CountListener countListener;
    @Nullable
    private StatusMutationListener statusMutationListener;

    public TagsAdapter(@NonNull TagFilterActivity cont, boolean online) {
        this(cont, null, online ? TagMode.ONLINE : TagMode.OFFLINE);
    }

    public TagsAdapter(@NonNull TagFilterActivity cont, @NonNull TagType type) {
        this(cont, type, TagMode.TYPE);
    }

    private TagsAdapter(@NonNull TagFilterActivity cont, @Nullable TagType type, @NonNull TagMode mode) {
        this.context = cont;
        this.type = type;
        this.tagMode = mode;

        this.accentColor = ThemeHelper.resolveColor(cont, androidx.appcompat.R.attr.colorPrimary, cont.getColor(R.color.colorPrimary));
        this.dangerColor = ThemeHelper.resolveColor(cont, R.attr.metaDanger, cont.getColor(R.color.meta_danger));
        this.surfaceColor = ThemeHelper.resolveColor(cont, R.attr.metaSurface, cont.getColor(R.color.meta_surface));
        this.borderColor = ThemeHelper.resolveColor(cont, R.attr.metaBorder, cont.getColor(R.color.meta_border));
        this.textPrimaryColor = ThemeHelper.resolveColor(cont, R.attr.metaTextPrimary, cont.getColor(R.color.meta_text_primary));
        boolean dark = ThemeHelper.isDarkThemeActive(cont);
        this.acceptedCardBg = ColorUtils.compositeColors(
            ColorUtils.setAlphaComponent(accentColor, dark ? 42 : 24), surfaceColor);
        this.avoidedCardBg = ColorUtils.compositeColors(
            ColorUtils.setAlphaComponent(dangerColor, dark ? 44 : 26), surfaceColor);
        this.onlineBorderColor = ColorUtils.setAlphaComponent(dangerColor, 140);
        this.defaultStrokePx = ThemeHelper.dp(cont, 1);
        this.activeStrokePx = Math.max(2, defaultStrokePx);
        this.accentTint = ColorStateList.valueOf(accentColor);
        this.dangerTint = ColorStateList.valueOf(dangerColor);

        setHasStableIds(true);
    }

    public static void submitBackgroundTask(@NonNull Runnable task) {
        QUERY_EXECUTOR.execute(task);
    }

    public void setCountListener(@Nullable CountListener listener) {
        this.countListener = listener;
    }

    public void setStatusMutationListener(@Nullable StatusMutationListener listener) {
        this.statusMutationListener = listener;
    }

    public void loadIfNeeded(@Nullable String rawQuery, int dataRevision, boolean userTyping, boolean forceReload) {
        if (closed) return;
        int scopeId = resolveScopeId();
        int effectiveMinCount = tagMode == TagMode.TYPE ? TagV2.getMinCount() : 0;
        TagFilterPolicy.QuerySignature nextSig = new TagFilterPolicy.QuerySignature(
            rawQuery,
            scopeId,
            TagV2.isSortedByName(),
            effectiveMinCount,
            dataRevision
        );
        if (!forceReload && !TagFilterPolicy.shouldReload(lastLoadedSignature, nextSig)
            && !TagFilterPolicy.shouldReload(lastScheduledSignature, nextSig)) {
            return;
        }
        if (!forceReload && lastScheduledSignature != null && lastScheduledSignature.equals(nextSig)) {
            return;
        }
        lastScheduledSignature = nextSig;
        if (pendingQueryTask != null) {
            mainHandler.removeCallbacks(pendingQueryTask);
            pendingQueryTask = null;
        }
        final int generation = queryGeneration.incrementAndGet();
        final String query = nextSig.getNormalizedQuery();
        final boolean sortByName = nextSig.isSortByName();
        final boolean online = tagMode == TagMode.ONLINE;

        Runnable dispatchTask = () -> {
            pendingQueryTask = null;
            if (!TagFilterPolicy.shouldApplyResult(generation, queryGeneration.get(), closed)) {
                return;
            }
            QUERY_EXECUTOR.execute(() -> {
                if (!TagFilterPolicy.shouldApplyResult(generation, queryGeneration.get(), closed)) {
                    return;
                }
                Cursor newCursor = Queries.TagTable.getFilterCursor(query, type, online, sortByName);
                int newCount = newCursor.getCount();
                mainHandler.post(() -> swapCursor(newCursor, newCount, generation, nextSig));
            });
        };

        long delayMs = TagFilterPolicy.resolveDebounceDelayMs(userTyping);
        if (delayMs > 0L) {
            pendingQueryTask = dispatchTask;
            mainHandler.postDelayed(dispatchTask, delayMs);
        } else {
            dispatchTask.run();
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private void swapCursor(
        @NonNull Cursor newCursor,
        int newCount,
        int generation,
        @NonNull TagFilterPolicy.QuerySignature signature
    ) {
        if (!TagFilterPolicy.shouldApplyResult(generation, queryGeneration.get(), closed)) {
            if (!newCursor.isClosed()) {
                newCursor.close();
            }
            return;
        }
        Cursor oldCursor = cursor;
        cursor = newCursor;
        lastLoadedSignature = signature;
        localStatusOverrides.clear();
        cacheColumns(newCursor);
        notifyDataSetChanged();
        if (oldCursor != null && !oldCursor.isClosed()) {
            oldCursor.close();
        }
        if (countListener != null) {
            countListener.onCountChanged(newCount);
        }
    }

    private void cacheColumns(@Nullable Cursor c) {
        if (c == null || c.isClosed()) {
            colId = -1;
            colName = -1;
            colCount = -1;
            colType = -1;
            colStatus = -1;
            return;
        }
        colId = c.getColumnIndex(Queries.TagTable.IDTAG);
        colName = c.getColumnIndex(Queries.TagTable.NAME);
        colCount = c.getColumnIndex(Queries.TagTable.COUNT);
        colType = c.getColumnIndex(Queries.TagTable.TYPE);
        colStatus = c.getColumnIndex(Queries.TagTable.STATUS);
    }

    private int resolveScopeId() {
        if (tagMode == TagMode.OFFLINE) return TagFilterPolicy.SCOPE_APPLIED;
        if (tagMode == TagMode.ONLINE) return TagFilterPolicy.SCOPE_ONLINE;
        return type != null ? type.getId() : TagFilterPolicy.SCOPE_APPLIED;
    }

    public void close() {
        closed = true;
        queryGeneration.incrementAndGet();
        if (pendingQueryTask != null) {
            mainHandler.removeCallbacks(pendingQueryTask);
            pendingQueryTask = null;
        }
        Cursor current = cursor;
        cursor = null;
        if (current != null && !current.isClosed()) {
            current.close();
        }
        localStatusOverrides.clear();
    }

    @Override
    public long getItemId(int position) {
        if (cursor == null || cursor.isClosed() || colId < 0 || !cursor.moveToPosition(position)) {
            return RecyclerView.NO_ID;
        }
        return cursor.getInt(colId);
    }

    @NonNull
    @Override
    public TagsAdapter.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.entry_tag_layout, parent, false);
        ViewHolder holder = new ViewHolder(view);
        FluentMotion.attachPressScale(holder.card, 0.97f);
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull final TagsAdapter.ViewHolder holder, int position) {
        if (cursor == null || cursor.isClosed() || colId < 0 || !cursor.moveToPosition(position)) {
            return;
        }
        int id = cursor.getInt(colId);
        String name = cursor.getString(colName);
        int count = cursor.getInt(colCount);
        TagType itemType = TagType.values[cursor.getInt(colType)];
        TagStatus dbStatus = TagStatus.values()[cursor.getInt(colStatus)];
        TagStatus override = localStatusOverrides.get(id);
        TagStatus currentStatus = override != null ? override : dbStatus;

        final Tag ent = new Tag(name, count, id, itemType, currentStatus);
        holder.title.setText(name);
        holder.count.setText(formatTagCount(count));

        boolean onlineBlacklisted = logged && Login.isOnlineTags(ent);
        TagStatus effectiveStatus = tagMode == TagMode.ONLINE ? TagStatus.AVOIDED : currentStatus;
        applyVisualState(holder, effectiveStatus, onlineBlacklisted);

        holder.card.setOnClickListener(v -> {
            switch (tagMode) {
                case OFFLINE:
                case TYPE:
                    TagStatus prev = ent.getStatus();
                    if (prev == TagStatus.DEFAULT && context.isMaxTagLimitReached()) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.tags_max_reached, TagV2.MAXTAGS),
                            Toast.LENGTH_LONG
                        ).show();
                        return;
                    }
                    TagStatus next = nextTagStatus(prev);
                    ent.setStatus(next);
                    localStatusOverrides.put(ent.getId(), next);
                    applyVisualState(holder, next, logged && Login.isOnlineTags(ent));
                    final Tag snapshot = new Tag(ent.getName(), ent.getCount(), ent.getId(), ent.getType(), next);
                    QUERY_EXECUTOR.execute(() -> Queries.TagTable.updateTag(snapshot));
                    if (statusMutationListener != null) {
                        int updatedRevision = statusMutationListener.onTagStatusMutated(prev, next);
                        if (lastLoadedSignature != null) {
                            lastLoadedSignature = lastLoadedSignature.withDataRevision(updatedRevision);
                        }
                        if (lastScheduledSignature != null) {
                            lastScheduledSignature = lastScheduledSignature.withDataRevision(updatedRevision);
                        }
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

    @NonNull
    private static TagStatus nextTagStatus(@NonNull TagStatus current) {
        switch (current) {
            case ACCEPTED:
                return TagStatus.AVOIDED;
            case AVOIDED:
                return TagStatus.DEFAULT;
            case DEFAULT:
            default:
                return TagStatus.ACCEPTED;
        }
    }

    @Override
    public int getItemCount() {
        return cursor == null || cursor.isClosed() ? 0 : cursor.getCount();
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
                            QUERY_EXECUTOR.execute(() -> {
                                if (add) Login.addOnlineTag(tag);
                                else Login.removeOnlineTag(tag);
                                mainHandler.post(() -> {
                                    if (!closed) {
                                        context.onOnlineBlacklistMutated();
                                    }
                                });
                            });
                        }
                    }
                }
            });
    }

    private void applyVisualState(@NonNull ViewHolder holder, @NonNull TagStatus status, boolean onlineBlacklisted) {
        switch (status) {
            case ACCEPTED:
                holder.card.setCardBackgroundColor(acceptedCardBg);
                holder.card.setStrokeColor(accentColor);
                holder.card.setStrokeWidth(activeStrokePx);
                holder.imgView.setVisibility(View.VISIBLE);
                holder.imgView.setImageResource(R.drawable.ic_check);
                holder.imgView.setImageTintList(accentTint);
                holder.title.setTextColor(accentColor);
                holder.title.setTypeface(null, Typeface.BOLD);
                holder.title.setPaintFlags(holder.title.getPaintFlags() & (~Paint.STRIKE_THRU_TEXT_FLAG));
                break;
            case AVOIDED:
                holder.card.setCardBackgroundColor(avoidedCardBg);
                holder.card.setStrokeColor(dangerColor);
                holder.card.setStrokeWidth(activeStrokePx);
                holder.imgView.setVisibility(View.VISIBLE);
                holder.imgView.setImageResource(R.drawable.ic_close);
                holder.imgView.setImageTintList(dangerTint);
                holder.title.setTextColor(dangerColor);
                holder.title.setTypeface(null, Typeface.NORMAL);
                holder.title.setPaintFlags(holder.title.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
                break;
            case DEFAULT:
            default:
                holder.card.setCardBackgroundColor(surfaceColor);
                holder.card.setStrokeColor(onlineBlacklisted ? onlineBorderColor : borderColor);
                holder.card.setStrokeWidth(defaultStrokePx);
                if (onlineBlacklisted) {
                    holder.imgView.setVisibility(View.VISIBLE);
                    holder.imgView.setImageResource(R.drawable.ic_star_border);
                    holder.imgView.setImageTintList(dangerTint);
                } else {
                    holder.imgView.setVisibility(View.GONE);
                    holder.imgView.setImageDrawable(null);
                }
                holder.title.setTextColor(textPrimaryColor);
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
