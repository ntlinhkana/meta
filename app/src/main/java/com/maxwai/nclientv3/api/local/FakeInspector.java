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
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class FakeInspector extends ThreadAsyncTask<LocalAdapter.LocalHost, LocalAdapter.LocalHost, LocalAdapter.LocalHost> {
    private static final int SCAN_BATCH_SIZE = 50;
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
        parent.mkdirs();
        File[] files = parent.listFiles();
        if (files == null || files.length == 0) return host;

        List<File> directories = new ArrayList<>(files.length);
        for (File f : files) {
            if (f != null && f.isDirectory()) {
                directories.add(f);
            }
        }
        if (directories.isEmpty()) return host;

        int threads = Math.min(4, Math.max(2, Runtime.getRuntime().availableProcessors()));
        if (directories.size() <= 4) threads = 1;

        List<LocalGallery> batch = new ArrayList<>(SCAN_BATCH_SIZE);
        if (threads == 1) {
            for (File dir : directories) {
                LocalGallery lg = new LocalGallery(dir, false);
                if (lg.isValid()) {
                    batch.add(lg);
                } else {
                    LogUtility.d("Invalid path: " + dir.getAbsolutePath());
                }
            }
        } else {
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                List<Callable<LocalGallery>> tasks = new ArrayList<>(directories.size());
                for (final File dir : directories) {
                    tasks.add(() -> new LocalGallery(dir, false));
                }
                List<Future<LocalGallery>> futures = pool.invokeAll(tasks);
                for (int i = 0; i < futures.size(); i++) {
                    try {
                        LocalGallery lg = futures.get(i).get();
                        if (lg != null && lg.isValid()) {
                            batch.add(lg);
                            if (batch.size() >= SCAN_BATCH_SIZE) {
                                localAdapter.addGalleries(new ArrayList<>(batch));
                                batch.clear();
                            }
                        } else {
                            LogUtility.d("Invalid path: " + directories.get(i).getAbsolutePath());
                        }
                    } catch (Exception e) {
                        LogUtility.w("Skipped unreadable gallery folder", e);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                pool.shutdownNow();
            }
        }

        if (!batch.isEmpty()) {
            localAdapter.addGalleries(batch);
            batch.clear();
        }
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
}
