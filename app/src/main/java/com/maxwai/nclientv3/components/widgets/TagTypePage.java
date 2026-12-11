package com.maxwai.nclientv3.components.widgets;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.TagFilterActivity;
import com.maxwai.nclientv3.adapters.TagsAdapter;
import com.maxwai.nclientv3.api.enums.TagType;
import com.maxwai.nclientv3.async.ScrapeTags;
import com.maxwai.nclientv3.components.views.FluentEmptyStateView;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.TagV2;

public class TagTypePage extends Fragment {
    private TagType type;
    private RecyclerView recyclerView;
    private FluentEmptyStateView emptyState;
    private TagFilterActivity activity;
    private TagsAdapter adapter;

    public TagTypePage() {
    }

    private static int getTag(int page) {
        switch (page) {
            case 0:
                return TagType.UNKNOWN.getId();
            case 1:
                return TagType.TAG.getId();
            case 2:
                return TagType.ARTIST.getId();
            case 3:
                return TagType.CHARACTER.getId();
            case 4:
                return TagType.PARODY.getId();
            case 5:
                return TagType.GROUP.getId();
            case 6:
                return TagType.CATEGORY.getId();
        }
        return -1;
    }

    public static TagTypePage newInstance(int page) {
        TagTypePage fragment = new TagTypePage();
        Bundle args = new Bundle();
        args.putInt("TAGTYPE", getTag(page));
        fragment.setArguments(args);
        return fragment;
    }

    public RecyclerView getRecyclerView() {
        return recyclerView;
    }

    public TagType getTagType() {
        return type;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        activity = (TagFilterActivity) getActivity();
        type = TagType.values[requireArguments().getInt("TAGTYPE")];
        View rootView = inflater.inflate(R.layout.fragment_tag_filter, container, false);
        recyclerView = rootView.findViewById(R.id.recycler);
        emptyState = rootView.findViewById(R.id.empty_state);
        if (emptyState != null) {
            boolean appliedTab = type.equals(TagType.UNKNOWN);
            emptyState.configure(
                R.drawable.ic_hashtag,
                appliedTab ? R.string.meta_empty_applied_tags_title : R.string.meta_empty_tags_title,
                appliedTab ? R.string.meta_empty_applied_tags_sub : R.string.meta_empty_tags_sub,
                0,
                null
            );
        }
        RecyclerView.ItemAnimator animator = recyclerView.getItemAnimator();
        if (animator instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) animator).setSupportsChangeAnimations(false);
        }
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (activity != null && isResumed()) {
                    activity.onActiveListScrolled(dy);
                }
            }
        });
        Global.applyFastScroller(recyclerView);
        loadTags();
        return rootView;
    }

    @Override
    public void onDestroyView() {
        if (adapter != null) {
            adapter.close();
            adapter = null;
        }
        recyclerView = null;
        emptyState = null;
        super.onDestroyView();
    }

    public void loadTags() {
        if (activity == null || recyclerView == null) return;
        recyclerView.setLayoutManager(new CustomGridLayoutManager(
            activity,
            getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? 4 : 2
        ));
        if (type.equals(TagType.UNKNOWN)) adapter = new TagsAdapter(activity, false);
        else if (type.equals(TagType.CATEGORY)) adapter = new TagsAdapter(activity, true);
        else adapter = new TagsAdapter(activity, type);
        adapter.setCountListener(this::updateEmptyState);
        adapter.setStatusMutationListener(activity::onTagStatusMutated);
        recyclerView.setAdapter(adapter);
        adapter.loadIfNeeded(activity.getCurrentQuery(), activity.getDataRevision(), false, true);
    }

    private void updateEmptyState(int count) {
        if (emptyState == null || !isAdded()) return;
        emptyState.setVisibleAnimated(count == 0);
    }

    public void syncQuery(@Nullable String query, int dataRevision, boolean userTyping) {
        if (adapter != null) {
            adapter.loadIfNeeded(query, dataRevision, userTyping, false);
        }
    }

    public void forceReload(@Nullable String query, int dataRevision) {
        if (adapter != null) {
            adapter.loadIfNeeded(query, dataRevision, false, true);
        }
    }

    public void reset(@Nullable String query, @NonNull Runnable onResetComplete) {
        if (activity == null) return;
        if (type.equals(TagType.UNKNOWN)) {
            TagsAdapter.submitBackgroundTask(() -> {
                TagV2.resetAllStatus();
                activity.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    onResetComplete.run();
                });
            });
        } else if (!type.equals(TagType.CATEGORY)) {
            ScrapeTags.startWork(activity);
            onResetComplete.run();
        }
    }
}
