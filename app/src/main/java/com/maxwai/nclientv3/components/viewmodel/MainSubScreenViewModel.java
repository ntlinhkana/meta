package com.maxwai.nclientv3.components.viewmodel;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModel;

import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.components.Ranges;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.SortType;

import java.util.ArrayList;
import java.util.List;

public class MainSubScreenViewModel extends ViewModel {
    private final List<GenericGallery> galleries = new ArrayList<>();
    private final ArrayList<Tag> searchTags = new ArrayList<>();
    private boolean loaded = false;
    private int page = 1;
    private int pageCount = 1;
    @Nullable
    private SortType sortType = null;
    @NonNull
    private String searchQuery = "";
    @Nullable
    private Ranges searchRanges = null;
    @Nullable
    private Tag singleTag = null;
    private int scrollPosition = 0;
    private int scrollOffset = 0;
    private int requestGeneration = 0;

    public boolean isLoaded() {
        return loaded;
    }

    @NonNull
    public List<GenericGallery> getGalleries() {
        return new ArrayList<>(galleries);
    }

    public void setFeed(
        @NonNull List<GenericGallery> items,
        @Nullable SortType sort,
        int currentPage,
        int totalPages
    ) {
        galleries.clear();
        galleries.addAll(items);
        sortType = sort;
        page = Math.max(1, currentPage);
        pageCount = Math.max(1, totalPages);
        loaded = true;
    }

    public void appendGalleries(
        @NonNull List<GenericGallery> more,
        int currentPage,
        int totalPages
    ) {
        galleries.addAll(more);
        page = Math.max(1, currentPage);
        pageCount = Math.max(1, totalPages);
        loaded = true;
    }

    public void clearFeed() {
        galleries.clear();
        loaded = false;
        page = 1;
        pageCount = 1;
        scrollPosition = 0;
        scrollOffset = 0;
    }

    public int getPage() {
        return page;
    }

    public int getPageCount() {
        return pageCount;
    }

    @Nullable
    public SortType getSortType() {
        return sortType;
    }

    public void setSortType(@Nullable SortType sortType) {
        this.sortType = sortType;
    }

    public void setSearchContext(
        @Nullable String query,
        @Nullable List<Tag> tags,
        @Nullable Ranges ranges,
        @Nullable Tag tag
    ) {
        searchQuery = query == null ? "" : query;
        searchTags.clear();
        if (tags != null) {
            searchTags.addAll(tags);
        }
        searchRanges = ranges;
        singleTag = tag;
    }

    @NonNull
    public String getSearchQuery() {
        return searchQuery;
    }

    @NonNull
    public ArrayList<Tag> getSearchTags() {
        return new ArrayList<>(searchTags);
    }

    @Nullable
    public Ranges getSearchRanges() {
        return searchRanges;
    }

    @Nullable
    public Tag getSingleTag() {
        return singleTag;
    }

    public void saveScroll(int position, int offset) {
        scrollPosition = Math.max(0, position);
        scrollOffset = offset;
    }

    public int getScrollPosition() {
        return scrollPosition;
    }

    public int getScrollOffset() {
        return scrollOffset;
    }

    public int nextRequestGeneration() {
        return ++requestGeneration;
    }

    public int getRequestGeneration() {
        return requestGeneration;
    }

    public void invalidateRequests() {
        requestGeneration++;
    }
}
