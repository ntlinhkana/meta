package com.maxwai.nclientv3.async.downloader;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;

public class DownloadQueue {
    private static final List<GalleryDownloaderManager> downloadQueue = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArraySet<DownloadObserver> globalObservers = new CopyOnWriteArraySet<>();

    public static void add(GalleryDownloaderManager x) {
        for (GalleryDownloaderManager manager : downloadQueue)
            if (x.downloader().getId() == manager.downloader().getId()) {
                attachGlobalObservers(manager.downloader());
                if (manager.downloader().getStatus() != GalleryDownloaderV2.Status.DOWNLOADING) {
                    manager.downloader().setStatus(GalleryDownloaderV2.Status.NOT_STARTED);
                    givePriority(manager.downloader());
                }
                return;
            }
        attachGlobalObservers(x.downloader());
        downloadQueue.add(x);
    }

    private static void attachGlobalObservers(GalleryDownloaderV2 downloader) {
        for (DownloadObserver observer : globalObservers) {
            downloader.addObserver(observer);
        }
    }

    @Nullable
    public static GalleryDownloaderV2 findById(int galleryId) {
        if (galleryId <= 0) return null;
        for (GalleryDownloaderManager manager : downloadQueue) {
            if (manager.downloader().getId() == galleryId) {
                return manager.downloader();
            }
        }
        return null;
    }

    public static GalleryDownloaderV2 fetchForData() {
        for (GalleryDownloaderManager x : downloadQueue)
            if (!x.downloader().hasData()) return x.downloader();
        return null;
    }

    public static GalleryDownloaderManager fetch() {
        for (GalleryDownloaderManager x : downloadQueue)
            if (x.downloader().canBeFetched()) return x;
        return null;
    }

    public static CopyOnWriteArrayList<GalleryDownloaderV2> getDownloaders() {
        CopyOnWriteArrayList<GalleryDownloaderV2> downloaders = new CopyOnWriteArrayList<>();
        for (GalleryDownloaderManager manager : downloadQueue)
            downloaders.add(manager.downloader());
        return downloaders;
    }

    public static void addObserver(DownloadObserver observer) {
        if (observer == null) return;
        globalObservers.add(observer);
        for (GalleryDownloaderManager manager : downloadQueue)
            manager.downloader().addObserver(observer);
    }

    public static void removeObserver(DownloadObserver observer) {
        if (observer == null) return;
        globalObservers.remove(observer);
        for (GalleryDownloaderManager manager : downloadQueue)
            manager.downloader().removeObserver(observer);
    }

    private static GalleryDownloaderManager findManagerFromDownloader(GalleryDownloaderV2 downloader) {
        for (GalleryDownloaderManager manager : downloadQueue)
            if (manager.downloader() == downloader)
                return manager;
        return null;
    }

    public static void remove(GalleryDownloaderV2 downloader, boolean cancel) {
        GalleryDownloaderManager manager = findManagerFromDownloader(downloader);
        if (manager == null) return;
        if (cancel)
            downloader.setStatus(GalleryDownloaderV2.Status.CANCELED);
        downloadQueue.remove(manager);
    }

    public static void givePriority(GalleryDownloaderV2 downloader) {
        GalleryDownloaderManager manager = findManagerFromDownloader(downloader);
        if (manager == null) return;
        downloadQueue.remove(manager);
        downloadQueue.add(0, manager);
    }

}
