package com.maxwai.nclientv3.api.local;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.maxwai.nclientv3.LocalActivity;
import com.maxwai.nclientv3.adapters.LocalAdapter;
import com.maxwai.nclientv3.components.ThreadAsyncTask;
import com.maxwai.nclientv3.utility.LogUtility;

import java.io.File;
import java.util.ArrayList;

public class FakeInspector extends ThreadAsyncTask<LocalAdapter.LocalHost, LocalAdapter.LocalHost, LocalAdapter.LocalHost> {
    private final ArrayList<LocalGallery> galleries;
    private final ArrayList<String> invalidPaths;
    private LocalAdapter localAdapter;
    private final File rootFolder;
    private final File folder;

    public FakeInspector(LocalActivity activity, File folder) {
        this(wrapActivity(activity), folder);
    }

    public FakeInspector(@NonNull LocalAdapter.LocalHost host, File folder) {
        super(host.getHostActivity());
        this.rootFolder = folder;
        this.folder = new File(folder, "Download");
        galleries = new ArrayList<>();
        invalidPaths = new ArrayList<>();
    }

    public void execute(LocalActivity activity) {
        super.execute(wrapActivity(activity));
    }

    private static LocalAdapter.LocalHost wrapActivity(LocalActivity activity) {
        return new LocalAdapter.LocalHost() {
            @NonNull
            @Override
            public AppCompatActivity getHostActivity() {
                return activity;
            }

            @Nullable
            @Override
            public SwipeRefreshLayout getHostRefresher() {
                return activity.getRefresher();
            }

            @Override
            public int getColCount() {
                return activity.getColCount();
            }

            @NonNull
            @Override
            public String getQuery() {
                return activity.getQuery();
            }

            @Override
            public void setIdGalleryPosition(int id) {
                activity.setIdGalleryPosition(id);
            }

            @Override
            public void setAdapter(LocalAdapter adapter) {
                activity.setAdapter(adapter);
            }
        };
    }

    @Override
    protected LocalAdapter.LocalHost doInBackground(LocalAdapter.LocalHost host) {
        localAdapter = new LocalAdapter(host, new ArrayList<>());
        host.setAdapter(localAdapter);
        if (!this.folder.exists()) return host;
        publishProgress(host);
        File parent = this.folder;
        //noinspection ResultOfMethodCallIgnored
        parent.mkdirs();
        File[] files = parent.listFiles();
        if (files == null) return host;
        for (File f : files) if (f.isDirectory()) createGallery(f);
        for (String x : invalidPaths) LogUtility.d("Invalid path: " + x);
        localAdapter.addGalleries(galleries);
        galleries.clear();
        host.onLocalGalleriesLoaded(localAdapter.getDatasetSnapshot(), rootFolder);
        return host;
    }

    @Override
    protected void onProgressUpdate(LocalAdapter.LocalHost values) {
        SwipeRefreshLayout r = values.getHostRefresher();
        if (r != null) r.setRefreshing(true);
    }

    @Override
    protected void onPostExecute(LocalAdapter.LocalHost host) {
        SwipeRefreshLayout r = host.getHostRefresher();
        if (r != null) r.setRefreshing(false);
    }

    private void createGallery(final File file) {
        LocalGallery lg = new LocalGallery(file, false);
        if (lg.isValid()) {
            galleries.add(lg);
            if (galleries.size() == 50) {
                localAdapter.addGalleries(galleries);
                galleries.clear();
            }
        } else {
            LogUtility.e(lg);
            invalidPaths.add(file.getAbsolutePath());
        }
    }
}
