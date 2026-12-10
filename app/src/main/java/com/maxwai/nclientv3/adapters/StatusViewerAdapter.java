package com.maxwai.nclientv3.adapters;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.text.Layout;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.maxwai.nclientv3.GalleryActivity;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ImageDownloadUtility;
import com.maxwai.nclientv3.utility.LogUtility;

import org.json.JSONException;

import java.io.IOException;
import java.util.Locale;

public class StatusViewerAdapter extends RecyclerView.Adapter<GenericAdapter.ViewHolder> {
    private final String statusName;
    private final Activity context;
    @NonNull
    private String query = "";
    private boolean sortByTitle = false;
    @Nullable
    private Cursor galleries = null;

    public StatusViewerAdapter(Activity context, String statusName) {
        this.statusName = statusName;
        this.context = context;
        reloadGalleries();
    }

    @NonNull
    @Override
    public GenericAdapter.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.entry_layout, parent, false);
        return new GenericAdapter.ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull GenericAdapter.ViewHolder holder, int position) {
        Gallery ent = positionToGallery(holder.getBindingAdapterPosition());
        if (ent == null) return;
        GalleryCardBinder.resetCardState(holder.itemView, holder.imgView);
        ImageDownloadUtility.loadImage(context, ent.getThumbnail(), holder.imgView);
        GalleryCardBinder.bindMetadata(
            context,
            ent,
            holder.author,
            holder.title,
            holder.pages,
            holder.flagIcon,
            holder.flag,
            holder.parodyPill,
            holder.metaRow,
            holder.statusBar,
            holder.metaBody,
            Queries.StatusMangaTable.getStatus(ent.getId()).color,
            true
        );
        holder.title.setOnClickListener(v -> {
            Layout layout = holder.title.getLayout();
            if (layout != null && layout.getLineCount() > 0 && layout.getEllipsisCount(layout.getLineCount() - 1) > 0)
                holder.title.setMaxLines(6);
            else if (holder.title.getMaxLines() == 6) holder.title.setMaxLines(2);
            else holder.layout.performClick();
        });
        holder.layout.setOnClickListener(v -> {
            Intent intent = new Intent(context, GalleryActivity.class);
            LogUtility.d(ent + "");
            intent.putExtra(context.getPackageName() + ".GALLERY", ent);
            context.startActivity(intent);
            FluentMotion.applyGalleryOpenTransition(context);
        });
        holder.layout.setOnLongClickListener(v -> {
            View target = holder.metaBody != null ? holder.metaBody : holder.title;
            float nextAlpha = target.getAlpha() == 0f ? 1f : 0f;
            target.animate().alpha(nextAlpha).setDuration(100).start();
            holder.pages.animate().alpha(nextAlpha).setDuration(100).start();
            return true;
        });
    }

    @Nullable
    private Gallery positionToGallery(int position) {
        if (galleries != null && galleries.moveToPosition(position)) {
            return Queries.GalleryTable.cursorToGallery(context, galleries);
        }
        return null;
    }

    @Override
    public int getItemCount() {
        return galleries != null ? galleries.getCount() : 0;
    }

    public void setGalleries(@Nullable Cursor galleries) {
        if (this.galleries != null) this.galleries.close();
        this.galleries = galleries;
        context.runOnUiThread(this::notifyDataSetChanged);
    }

    public void reloadGalleries() {
        setGalleries(Queries.StatusMangaTable.getGalleryOfStatus(statusName, query, sortByTitle));
    }

    public void setQuery(@Nullable String newQuery) {
        query = newQuery == null ? "" : newQuery;
        reloadGalleries();
    }

    public void updateSort(boolean byTitle) {
        sortByTitle = byTitle;
        reloadGalleries();
    }

    public void update(String newQuery, boolean byTitle) {
        if (query.equals(newQuery) && byTitle == sortByTitle) return;
        query = newQuery == null ? "" : newQuery;
        sortByTitle = byTitle;
        reloadGalleries();
    }
}
