package com.maxwai.nclientv3.components.viewmodel;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModel;

import com.maxwai.nclientv3.api.SimpleGallery;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.enums.SortType;
import com.maxwai.nclientv3.api.local.LocalGallery;
import com.maxwai.nclientv3.components.views.MetaBottomNavController;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Retained session state for the Single-Activity Fragment Host (MainActivity).
 * Survives Dark/Light/OLED theme toggles and configuration changes so tabs and
 * already-loaded feeds rebind immediately from memory with ZERO network re-fetch.
 */
public class MainHostViewModel extends ViewModel {
    private MetaBottomNavController.Tab activeTab = MetaBottomNavController.Tab.HOME;

    // Home feed retained state
    private final List<GenericGallery> homeGalleries = new ArrayList<>();
    private boolean homeLoaded = false;
    @Nullable
    private SortType homeSortType = null;
    private int homePage = 1;
    private int homePageCount = 1;
    private int homeScrollPosition = 0;
    private int homeScrollOffset = 0;
    private int homeRequestGeneration = 0;

    // Downloaded tab retained state
    private final List<LocalGallery> cachedLocalGalleries = new ArrayList<>();
    @Nullable
    private File cachedLocalFolder = null;
    private boolean localLoaded = false;

    // Favorite tab retained state
    private int favoritePage = 1;
    private boolean favoriteSortByTitle = false;
    @NonNull
    private String favoriteQuery = "";

    @NonNull
    public MetaBottomNavController.Tab getActiveTab() {
        return activeTab;
    }

    public void setActiveTab(@NonNull MetaBottomNavController.Tab activeTab) {
        this.activeTab = activeTab;
    }

    public boolean isHomeLoaded() {
        return homeLoaded;
    }

    @NonNull
    public List<GenericGallery> getHomeGalleries() {
        return new ArrayList<>(homeGalleries);
    }

    public void setHomeFeed(
        @NonNull List<GenericGallery> galleries,
        @Nullable SortType sortType,
        int page,
        int pageCount
    ) {
        homeGalleries.clear();
        for (GenericGallery g : galleries) {
            if (g instanceof SimpleGallery) {
                homeGalleries.add(g);
            }
        }
        homeSortType = sortType;
        homePage = Math.max(1, page);
        homePageCount = Math.max(1, pageCount);
        homeLoaded = true;
    }

    public void appendHomeGalleries(@NonNull List<GenericGallery> more, int page, int pageCount) {
        for (GenericGallery g : more) {
            if (g instanceof SimpleGallery) {
                homeGalleries.add(g);
            }
        }
        homePage = Math.max(1, page);
        homePageCount = Math.max(1, pageCount);
        homeLoaded = true;
    }

    public void clearHomeFeed() {
        homeGalleries.clear();
        homeLoaded = false;
        homePage = 1;
        homePageCount = 1;
        homeScrollPosition = 0;
        homeScrollOffset = 0;
    }

    @Nullable
    public SortType getHomeSortType() {
        return homeSortType;
    }

    public void setHomeSortType(@Nullable SortType homeSortType) {
        this.homeSortType = homeSortType;
    }

    public int getHomePage() {
        return homePage;
    }

    public int getHomePageCount() {
        return homePageCount;
    }

    public int getHomeScrollPosition() {
        return homeScrollPosition;
    }

    public int getHomeScrollOffset() {
        return homeScrollOffset;
    }

    public void saveHomeScroll(int position, int offset) {
        this.homeScrollPosition = Math.max(0, position);
        this.homeScrollOffset = offset;
    }

    public int nextHomeRequestGeneration() {
        return ++homeRequestGeneration;
    }

    public int getHomeRequestGeneration() {
        return homeRequestGeneration;
    }

    public void invalidateHomeRequests() {
        homeRequestGeneration++;
    }

    // Downloaded tab cache
    public boolean isLocalLoaded(@Nullable File folder) {
        return localLoaded && cachedLocalFolder != null && cachedLocalFolder.equals(folder);
    }

    @NonNull
    public ArrayList<LocalGallery> getCachedLocalGalleries() {
        return new ArrayList<>(cachedLocalGalleries);
    }

    public void setCachedLocalGalleries(@NonNull List<LocalGallery> galleries, @Nullable File folder) {
        cachedLocalGalleries.clear();
        cachedLocalGalleries.addAll(galleries);
        cachedLocalFolder = folder;
        localLoaded = true;
    }

    public void invalidateLocalCache() {
        localLoaded = false;
    }

    // Favorite tab state
    public int getFavoritePage() {
        return favoritePage;
    }

    public void setFavoritePage(int favoritePage) {
        this.favoritePage = Math.max(1, favoritePage);
    }

    public boolean isFavoriteSortByTitle() {
        return favoriteSortByTitle;
    }

    public void setFavoriteSortByTitle(boolean favoriteSortByTitle) {
        this.favoriteSortByTitle = favoriteSortByTitle;
    }

    @NonNull
    public String getFavoriteQuery() {
        return favoriteQuery;
    }

    public void setFavoriteQuery(@Nullable String favoriteQuery) {
        this.favoriteQuery = favoriteQuery == null ? "" : favoriteQuery;
    }
}
