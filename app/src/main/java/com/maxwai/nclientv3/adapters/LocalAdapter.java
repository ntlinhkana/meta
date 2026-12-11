package com.maxwai.nclientv3.adapters;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.text.Layout;
import android.util.SparseIntArray;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Filter;
import android.widget.Filterable;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.maxwai.nclientv3.GalleryActivity;
import com.maxwai.nclientv3.LocalActivity;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.api.InspectorV3;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.local.LocalGallery;
import com.maxwai.nclientv3.api.local.LocalSortComparators;
import com.maxwai.nclientv3.api.local.LocalSortType;
import com.maxwai.nclientv3.async.converters.CreatePdfOrZip;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.async.downloader.DownloadGalleryV2;
import com.maxwai.nclientv3.async.downloader.DownloadObserver;
import com.maxwai.nclientv3.async.downloader.DownloadQueue;
import com.maxwai.nclientv3.async.downloader.GalleryDownloaderV2;
import com.maxwai.nclientv3.components.classes.MultichoiceAdapter;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ImageDownloadUtility;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.Utility;
import com.maxwai.nclientv3.utility.network.NetworkUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

public class LocalAdapter extends MultichoiceAdapter<Object, LocalAdapter.ViewHolder> implements Filterable {
    public interface LocalHost {
        @NonNull
        AppCompatActivity getHostActivity();

        @Nullable
        SwipeRefreshLayout getHostRefresher();

        int getColCount();

        @NonNull
        String getQuery();

        void setIdGalleryPosition(int id);

        void setAdapter(LocalAdapter adapter);

        default void onLocalGalleriesLoaded(@NonNull List<LocalGallery> loaded, @NonNull File folder) {
        }

        default void onLocalCountUpdated(int visibleCount, int totalLocalCount, int activeDownloadCount) {
        }
    }

    private final SparseIntArray statuses = new SparseIntArray();
    private final LocalHost host;
    private final AppCompatActivity context;
    private final List<LocalGallery> dataset;
    private final List<GalleryDownloaderV2> galleryDownloaders;
    private final Comparator<Object> comparatorByName = (o1, o2) -> {
        if (o1 == o2) return 0;
        String s1 = o1 instanceof LocalGallery
            ? ((LocalGallery) o1).getSortTitle()
            : LocalSortComparators.normalizeKey(((GalleryDownloaderV2) o1).getPathTitle());
        String s2 = o2 instanceof LocalGallery
            ? ((LocalGallery) o2).getSortTitle()
            : LocalSortComparators.normalizeKey(((GalleryDownloaderV2) o2).getPathTitle());
        return s1.compareTo(s2);
    };
    private final Comparator<Object> comparatorByPageCount = (o1, o2) -> {
        if (o1 == o2) return 0;
        int p1 = o1 instanceof LocalGallery ? ((LocalGallery) o1).getSortPageCount() : 0;
        int p2 = o2 instanceof LocalGallery ? ((LocalGallery) o2).getSortPageCount() : 0;
        int cmp = Integer.compare(p1, p2);
        return cmp != 0 ? cmp : comparatorByName.compare(o1, o2);
    };
    private final Comparator<Object> comparatorByDate = (o1, o2) -> {
        if (o1 == o2) return 0;
        long d1 = o1 instanceof LocalGallery ? ((LocalGallery) o1).getSortDateMillis() : Long.MAX_VALUE;
        long d2 = o2 instanceof LocalGallery ? ((LocalGallery) o2).getSortDateMillis() : Long.MAX_VALUE;
        if (d1 != d2) return Long.compare(d1, d2);
        return comparatorByName.compare(o1, o2);
    };
    private final Comparator<Object> comparatorByArtist = (o1, o2) -> {
        if (o1 == o2) return 0;
        String s1 = o1 instanceof LocalGallery ? ((LocalGallery) o1).getSortArtist() : "";
        String s2 = o2 instanceof LocalGallery ? ((LocalGallery) o2).getSortArtist() : "";
        if (s1.isEmpty() && !s2.isEmpty()) return 1;
        if (!s1.isEmpty() && s2.isEmpty()) return -1;
        int cmp = s1.compareTo(s2);
        return cmp != 0 ? cmp : comparatorByName.compare(o1, o2);
    };
    private final Comparator<Object> comparatorByGroup = (o1, o2) -> {
        if (o1 == o2) return 0;
        String s1 = o1 instanceof LocalGallery ? ((LocalGallery) o1).getSortGroup() : "";
        String s2 = o2 instanceof LocalGallery ? ((LocalGallery) o2).getSortGroup() : "";
        if (s1.isEmpty() && !s2.isEmpty()) return 1;
        if (!s1.isEmpty() && s2.isEmpty()) return -1;
        int cmp = s1.compareTo(s2);
        return cmp != 0 ? cmp : comparatorByName.compare(o1, o2);
    };

    private List<Object> filter;
    @NonNull
    private String lastQuery;
    private final DownloadObserver observer = new DownloadObserver() {
        private void updatePosition(GalleryDownloaderV2 downloader) {
            final int id = filter.indexOf(downloader);
            if (id >= 0) context.runOnUiThread(() -> notifyItemChanged(id));
        }

        @Override
        public void triggerStartDownload(GalleryDownloaderV2 downloader) {
            updatePosition(downloader);
        }

        @Override
        public void triggerUpdateProgress(GalleryDownloaderV2 downloader, int reach, int total) {
            updatePosition(downloader);
        }

        @Override
        public void triggerEndDownload(GalleryDownloaderV2 downloader) {
            LocalGallery l = downloader.localGallery();
            galleryDownloaders.remove(downloader);
            if (l != null) {
                dataset.remove(l);
                dataset.add(l);
                LogUtility.d(l);
                sortElements();
            }
            context.runOnUiThread(() -> notifyItemRangeChanged(0, getItemCount()));
        }

        @Override
        public void triggerCancelDownload(GalleryDownloaderV2 downloader) {
            removeDownloader(downloader);
        }

        @Override
        public void triggerPauseDownload(GalleryDownloaderV2 downloader) {
            context.runOnUiThread(() -> notifyItemChanged(filter.indexOf(downloader)));
        }
    };
    private int colCount;

    public LocalAdapter(LocalActivity cont, ArrayList<LocalGallery> myDataset) {
        this(new LocalHost() {
            @NonNull
            @Override
            public AppCompatActivity getHostActivity() {
                return cont;
            }

            @Nullable
            @Override
            public SwipeRefreshLayout getHostRefresher() {
                return cont.getRefresher();
            }

            @Override
            public int getColCount() {
                return cont.getColCount();
            }

            @NonNull
            @Override
            public String getQuery() {
                return cont.getQuery();
            }

            @Override
            public void setIdGalleryPosition(int id) {
                cont.setIdGalleryPosition(id);
            }

            @Override
            public void setAdapter(LocalAdapter adapter) {
                cont.setAdapter(adapter);
            }
        }, myDataset);
    }

    public LocalAdapter(@NonNull LocalHost host, ArrayList<LocalGallery> myDataset) {
        this.host = host;
        this.context = host.getHostActivity();
        dataset = new CopyOnWriteArrayList<>(myDataset);
        colCount = host.getColCount();
        galleryDownloaders = DownloadQueue.getDownloaders();
        lastQuery = host.getQuery();
        filter = new ArrayList<>(myDataset);
        filter.addAll(galleryDownloaders);

        DownloadQueue.addObserver(observer);
        sortElements();
    }

    public List<LocalGallery> getDatasetSnapshot() {
        return new ArrayList<>(dataset);
    }

    static void startGallery(android.app.Activity context, File directory) {
        if (!directory.isDirectory()) return;
        new Thread(() -> {
            LocalGallery ent = new LocalGallery(directory);
            ent.calculateSizes();
            Intent intent = new Intent(context, GalleryActivity.class);
            intent.putExtra(context.getPackageName() + ".GALLERY", ent);
            intent.putExtra(context.getPackageName() + ".ISLOCAL", true);
            context.runOnUiThread(() -> {
                context.startActivity(intent);
                FluentMotion.applyGalleryOpenTransition(context);
            });
        }).start();
    }

    public void addGalleries(@Nullable List<LocalGallery> gallery) {
        if (gallery != null && !gallery.isEmpty()) {
            dataset.removeAll(gallery);
            dataset.addAll(gallery);
            sortElements();
            context.runOnUiThread(() -> notifyItemRangeChanged(0, getItemCount()));
        }
    }

    @Override
    protected ViewGroup getMaster(ViewHolder holder) {
        return holder.layout;
    }

    @Override
    protected Object getItemAt(int position) {
        return filter.get(position);
    }

    private CopyOnWriteArrayList<Object> createHash(List<GalleryDownloaderV2> galleryDownloaders, List<LocalGallery> dataset) {
        HashMap<String, GalleryDownloaderV2> activeMap = new HashMap<>(galleryDownloaders.size());
        for (GalleryDownloaderV2 gall : galleryDownloaders) {
            if (gall != null && gall.getPathTitle().toLowerCase(Locale.US).contains(lastQuery))
                activeMap.put(gall.getTruePathTitle(), gall);
        }

        HashMap<String, LocalGallery> localMap = new HashMap<>(dataset.size());
        for (LocalGallery gall : dataset) {
            if (gall != null && gall.getTitle().toLowerCase(Locale.US).contains(lastQuery)
                && !activeMap.containsKey(gall.getTrueTitle())) {
                localMap.put(gall.getTrueTitle(), gall);
            }
        }

        ArrayList<Object> activeList = new ArrayList<>(activeMap.values());
        ArrayList<Object> localList = new ArrayList<>(localMap.values());
        sortItems(localList);

        ArrayList<Object> combined = new ArrayList<>(activeList.size() + localList.size());
        combined.addAll(activeList);
        combined.addAll(localList);
        return new CopyOnWriteArrayList<>(combined);
    }

    private void sortItems(ArrayList<Object> arr) {
        LocalSortType type = Global.getLocalSortType();
        if (type.type == LocalSortType.Type.RANDOM) {
            Collections.shuffle(arr, Utility.RANDOM);
        } else {
            try {
                arr.sort(getComparator(type.type));
            } catch (IllegalArgumentException ignore) {
            }
            if (type.descending) Collections.reverse(arr);
        }
    }

    private Comparator<Object> getComparator(LocalSortType.Type type) {
        switch (type) {
            case DATE:
                return comparatorByDate;
            case TITLE:
                return comparatorByName;
            case PAGE_COUNT:
                return comparatorByPageCount;
            case ARTIST:
                return comparatorByArtist;
            case GROUP:
                return comparatorByGroup;
        }
        return comparatorByName;
    }

    public void setColCount(int colCount) {
        this.colCount = colCount;
    }

    private void sortElements() {
        filter = createHash(galleryDownloaders, dataset);
        notifyHostCount();
    }

    private void notifyHostCount() {
        context.runOnUiThread(() -> host.onLocalCountUpdated(filter.size(), dataset.size(), galleryDownloaders.size()));
    }

    @NonNull
    @Override
    protected ViewHolder onCreateMultichoiceViewHolder(@NonNull ViewGroup parent, int viewType) {
        int id = viewType == 0 ? R.layout.entry_layout : R.layout.entry_download_layout;
        return new ViewHolder(LayoutInflater.from(parent.getContext()).inflate(id, parent, false));
    }

    @Override
    public int getItemViewType(int position) {
        return filter.get(position) instanceof LocalGallery ? 0 : 1;
    }

    private void bindGallery(@NonNull final ViewHolder holder, LocalGallery ent) {
        GalleryCardBinder.resetCardState(holder.itemView, holder.imgView);
        ImageDownloadUtility.loadImage(context, ent.getPage(ent.getMin()), holder.imgView);
        int statusColor = statuses.get(ent.getId(), 0);
        if (statusColor == 0) {
            statusColor = Queries.StatusMangaTable.getStatus(ent.getId()).color;
            statuses.put(ent.getId(), statusColor);
        }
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
            statusColor,
            true
        );

        holder.title.setOnClickListener(v -> {
            Layout layout = holder.title.getLayout();
            if (layout != null && layout.getLineCount() > 0 && layout.getEllipsisCount(layout.getLineCount() - 1) > 0)
                holder.title.setMaxLines(6);
            else if (holder.title.getMaxLines() == 6) holder.title.setMaxLines(2);
            else holder.layout.performClick();
        });
        FluentMotion.attachPressScale(holder.itemView);
    }

    public void updateColor(int id) {
        if (id < 0) return;
        statuses.put(id, Queries.StatusMangaTable.getStatus(id).color);
        for (int i = 0; i < filter.size(); i++) {
            Object o = filter.get(i);
            if (!(o instanceof LocalGallery)) continue;
            LocalGallery lg = (LocalGallery) o;
            if (lg.getId() == id) notifyItemChanged(i);
        }
    }

    @Override
    protected void defaultMasterAction(int position) {
        if (position < 0 || filter.size() <= position) return;
        if (!(filter.get(position) instanceof LocalGallery)) return;
        LocalGallery lg = (LocalGallery) filter.get(position);
        startGallery(context, lg.getDirectory());
        host.setIdGalleryPosition(lg.getId());
    }

    private void bindDownload(@NonNull final ViewHolder holder, int position, GalleryDownloaderV2 downloader) {
        int percentage = downloader.getPercentage();
        int done = downloader.getDownloadedCount();
        int total = downloader.getTotalPage();
        ImageDownloadUtility.loadImage(context, downloader.getThumbnail(), holder.imgView);
        holder.title.setText(downloader.getPathTitle());
        holder.cancelButton.setOnClickListener(v -> removeDownloader(downloader));
        FluentMotion.attachPressScale(holder.cancelButton, 0.92f);
        FluentMotion.attachPressScale(holder.playButton, 0.92f);
        if (holder.openGalleryButton != null) {
            FluentMotion.attachPressScale(holder.openGalleryButton, 0.92f);
            boolean canOpen = downloader.getGallery() != null || downloader.getId() > 0;
            holder.openGalleryButton.setEnabled(canOpen);
            holder.openGalleryButton.setAlpha(canOpen ? 1f : 0.35f);
            holder.openGalleryButton.setOnClickListener(v -> openOriginalGallery(downloader));
        }
        GalleryDownloaderV2.Status st = downloader.getStatus();
        switch (st) {
            case PAUSED:
                holder.playButton.setImageResource(R.drawable.ic_play);
                holder.playButton.setOnClickListener(v -> {
                    downloader.setStatus(GalleryDownloaderV2.Status.NOT_STARTED);
                    DownloadQueue.givePriority(downloader);
                    DownloadGalleryV2.startWork(context);
                    notifyItemChanged(holder.getBindingAdapterPosition());
                });
                holder.progress.setText(String.format(Locale.US, "%s · %d/%d",
                    context.getString(R.string.meta_gallery_action_paused), done, total));
                break;
            case DOWNLOADING:
                holder.playButton.setImageResource(R.drawable.ic_pause);
                holder.playButton.setOnClickListener(v -> {
                    downloader.setStatus(GalleryDownloaderV2.Status.PAUSED);
                    notifyItemChanged(holder.getBindingAdapterPosition());
                });
                holder.progress.setText(String.format(Locale.US, "%d%% · %d/%d", percentage, done, total));
                break;
            case NOT_STARTED:
            default:
                holder.playButton.setImageResource(R.drawable.ic_play);
                holder.playButton.setOnClickListener(v -> {
                    DownloadQueue.givePriority(downloader);
                    DownloadGalleryV2.startWork(context);
                });
                holder.progress.setText(R.string.meta_gallery_action_queued);
                break;
        }
        holder.progress.setVisibility(View.VISIBLE);
        holder.progressBar.setIndeterminate(st == GalleryDownloaderV2.Status.NOT_STARTED);
        holder.progressBar.setProgress(percentage);
    }

    private void openOriginalGallery(@NonNull GalleryDownloaderV2 downloader) {
        Gallery loaded = downloader.getGallery();
        if (loaded != null && loaded.isValid()) {
            Intent intent = new Intent(context, GalleryActivity.class);
            intent.putExtra(context.getPackageName() + ".GALLERY", loaded);
            context.startActivity(intent);
            FluentMotion.applyGalleryOpenTransition(context);
            return;
        }
        int galleryId = downloader.getId();
        if (galleryId <= 0) return;
        if (!NetworkUtil.isOnline(context)) {
            android.widget.Toast.makeText(context, R.string.unable_to_connect_to_the_site, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        InspectorV3.galleryInspector(context, galleryId, new InspectorV3.DefaultInspectorResponse() {
            @Override
            public void onSuccess(List<GenericGallery> galleries) {
                if (galleries == null || galleries.isEmpty()) return;
                Intent intent = new Intent(context, GalleryActivity.class);
                intent.putExtra(context.getPackageName() + ".GALLERY", galleries.get(0));
                context.runOnUiThread(() -> {
                    if (context.isFinishing() || context.isDestroyed()) return;
                    context.startActivity(intent);
                    FluentMotion.applyGalleryOpenTransition(context);
                });
            }

            @Override
            public void onFailure(Exception e) {
                context.runOnUiThread(() -> {
                    if (context.isFinishing() || context.isDestroyed()) return;
                    android.widget.Toast.makeText(context, R.string.unable_to_connect_to_the_site, android.widget.Toast.LENGTH_SHORT).show();
                });
            }
        }).start();
    }

    private void removeDownloader(GalleryDownloaderV2 downloader) {
        int position = filter.indexOf(downloader);
        if (position < 0) return;
        filter.remove(position);
        DownloadQueue.remove(downloader, true);
        galleryDownloaders.remove(downloader);
        context.runOnUiThread(() -> notifyItemRemoved(position));
        notifyHostCount();
    }

    @Override
    public long getItemId(int position) {
        if (position == -1) return -1;
        return Objects.hash(filter.get(position).hashCode(), position);
    }

    @Override
    public void onBindMultichoiceViewHolder(@NonNull ViewHolder holder, int position) {
        if (filter.get(position) instanceof LocalGallery)
            bindGallery(holder, (LocalGallery) filter.get(position));
        else
            bindDownload(holder, position, (GalleryDownloaderV2) filter.get(position));
    }

    private void showDialogDelete() {
        FluentDialogs.showConfirmSheet(
            context,
            R.drawable.ic_delete,
            R.string.delete_galleries,
            context.getString(R.string.are_you_sure),
            getAllGalleries().trim(),
            R.string.yes,
            true,
            () -> {
                ArrayList<Object> coll = new ArrayList<>(getSelected());
                for (Object o : coll) {
                    filter.remove(o);
                    if (o instanceof LocalGallery) {
                        dataset.remove(o);
                        Global.recursiveDelete(((LocalGallery) o).getDirectory());
                    } else if (o instanceof GalleryDownloaderV2) {
                        DownloadQueue.remove((GalleryDownloaderV2) o, true);
                        galleryDownloaders.remove(o);
                    }
                }
                deselectAll();
                context.runOnUiThread(this::notifyDataSetChanged);
                notifyHostCount();
            }
        );
    }

    private String getAllGalleries() {
        StringBuilder builder = new StringBuilder();
        for (Object o : getSelected()) {
            if (o instanceof LocalGallery) builder.append(((LocalGallery) o).getTitle());
            else builder.append(((GalleryDownloaderV2) o).getTitle());
            builder.append('\n');
        }
        return builder.toString();
    }

    private void showDialogPDF() {
        FluentDialogs.showConfirmSheet(
            context,
            R.drawable.ic_pdf,
            R.string.create_pdf,
            null,
            getAllGalleries().trim(),
            R.string.yes,
            false,
            () -> {
                for (Object o : getSelected()) {
                    if (!(o instanceof LocalGallery)) continue;
                    CreatePdfOrZip.startWork(context, (LocalGallery) o, true);
                }
            }
        );
    }

    private void showDialogZip() {
        FluentDialogs.showConfirmSheet(
            context,
            R.drawable.ic_archive,
            R.string.create_zip,
            null,
            getAllGalleries().trim(),
            R.string.yes,
            false,
            () -> {
                for (Object o : getSelected()) {
                    if (!(o instanceof LocalGallery)) continue;
                    CreatePdfOrZip.startWork(context, (LocalGallery) o, false);
                }
            }
        );
    }

    public boolean hasSelectedClass(Class<?> c) {
        for (Object x : getSelected()) if (x.getClass() == c) return true;
        return false;
    }

    @Override
    public int getItemCount() {
        return filter.size();
    }

    @Override
    public Filter getFilter() {
        return new Filter() {
            @Override
            protected FilterResults performFiltering(CharSequence constraint) {
                String query = constraint.toString().toLowerCase(Locale.US);
                if (lastQuery.equals(query)) return null;
                FilterResults results = new FilterResults();
                lastQuery = query;
                results.values = createHash(galleryDownloaders, dataset);
                return results;
            }

            @SuppressLint("NotifyDataSetChanged")
            @SuppressWarnings("unchecked")
            @Override
            protected void publishResults(CharSequence constraint, FilterResults results) {
                if (results != null && results.values instanceof CopyOnWriteArrayList) {
                    filter = (CopyOnWriteArrayList<Object>) results.values;
                    context.runOnUiThread(() -> notifyDataSetChanged());
                    notifyHostCount();
                }
            }
        };
    }

    public void removeObserver() {
        DownloadQueue.removeObserver(observer);
    }

    public void viewRandom() {
        if (dataset.isEmpty()) return;
        int x = Utility.RANDOM.nextInt(dataset.size());
        startGallery(context, dataset.get(x).getDirectory());
    }

    public void sortChanged() {
        sortElements();
        context.runOnUiThread(() -> notifyItemRangeChanged(0, getItemCount()));
    }

    public void startSelected() {
        for (Object o : getSelected()) {
            if (!(o instanceof GalleryDownloaderV2)) continue;
            GalleryDownloaderV2 d = (GalleryDownloaderV2) o;
            if (d.getStatus() == GalleryDownloaderV2.Status.PAUSED)
                d.setStatus(GalleryDownloaderV2.Status.NOT_STARTED);
            DownloadGalleryV2.startWork(context);
        }
        context.runOnUiThread(this::notifyDataSetChanged);
    }

    public void pauseSelected() {
        for (Object o : getSelected()) {
            if (!(o instanceof GalleryDownloaderV2)) continue;
            GalleryDownloaderV2 d = (GalleryDownloaderV2) o;
            d.setStatus(GalleryDownloaderV2.Status.PAUSED);
        }
        context.runOnUiThread(this::notifyDataSetChanged);
    }

    public void deleteSelected() {
        showDialogDelete();
    }

    public void zipSelected() {
        showDialogZip();
    }

    public void pdfSelected() {
        showDialogPDF();
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView imgView, flagIcon;
        final View overlay, metaRow, statusBar, metaBody;
        final TextView title, pages, flag, progress, author, parodyPill;
        final ViewGroup layout;
        final ImageButton playButton, cancelButton, openGalleryButton;
        final ProgressBar progressBar;

        ViewHolder(View v) {
            super(v);
            imgView = v.findViewById(R.id.image);
            title = v.findViewById(R.id.title);
            pages = v.findViewById(R.id.pages);
            layout = v.findViewById(R.id.master_layout);
            flag = v.findViewById(R.id.flag);
            overlay = v.findViewById(R.id.overlay);
            author = v.findViewById(R.id.author);
            flagIcon = v.findViewById(R.id.flag_icon);
            parodyPill = v.findViewById(R.id.parody_pill);
            metaRow = v.findViewById(R.id.meta_row);
            statusBar = v.findViewById(R.id.status_bar);
            metaBody = v.findViewById(R.id.meta_body);
            progress = itemView.findViewById(R.id.progress);
            progressBar = itemView.findViewById(R.id.progressBar);
            playButton = itemView.findViewById(R.id.playButton);
            cancelButton = itemView.findViewById(R.id.cancelButton);
            openGalleryButton = itemView.findViewById(R.id.openGalleryButton);
        }
    }
}
