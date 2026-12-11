package com.maxwai.nclientv3.ui.main;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;

import com.maxwai.nclientv3.StatusViewerActivity;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.components.status.StatusManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class SectionsPagerAdapter extends FragmentStateAdapter {
    private List<String> statuses;

    public SectionsPagerAdapter(StatusViewerActivity context) {
        super(context.getSupportFragmentManager(), context.getLifecycle());
        statuses = new ArrayList<>(StatusManager.getNames());
    }

    public boolean refreshStatuses() {
        List<String> latest = StatusManager.getNames();
        if (latest.equals(statuses)) return false;
        statuses = new ArrayList<>(latest);
        return true;
    }

    @Nullable
    public String getStatusName(int position) {
        if (position < 0 || position >= statuses.size()) return null;
        return statuses.get(position);
    }

    @Nullable
    public CharSequence getPageTitle(int position) {
        if (position < 0 || position >= statuses.size()) return "";
        String status = statuses.get(position);
        int count = Queries.StatusMangaTable.getCountPerStatus(status);
        return String.format(Locale.US, "%s · %d", status, count);
    }

    @NonNull
    @Override
    public Fragment createFragment(int position) {
        return PlaceholderFragment.newInstance(statuses.get(position));
    }

    @Override
    public int getItemCount() {
        return statuses.size();
    }
}
