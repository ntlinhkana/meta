package com.maxwai.nclientv3;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.Toolbar;

import com.maxwai.nclientv3.adapters.ListAdapter;
import com.maxwai.nclientv3.api.SimpleGallery;
import com.maxwai.nclientv3.components.activities.BaseActivity;
import com.maxwai.nclientv3.settings.Global;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Dedicated Fluent UI screen for browsing Related Galleries (no bottom nav bar).
 * Uses the standard GalleryCardBinder grid and is structured so tag-based or paginated
 * recommendations can plug into the same adapter later cleanly.
 */
public class RelatedGalleriesActivity extends BaseActivity {
    public static final String EXTRA_RELATED = "com.meta.reader.RELATED_GALLERIES";
    public static final String EXTRA_SOURCE_TITLE = "com.meta.reader.RELATED_SOURCE_TITLE";

    @NonNull
    public static Intent createIntent(
        @NonNull Context context,
        @NonNull List<SimpleGallery> related,
        @Nullable String sourceTitle
    ) {
        Intent intent = new Intent(context, RelatedGalleriesActivity.class);
        intent.putParcelableArrayListExtra(EXTRA_RELATED, new ArrayList<>(related));
        if (sourceTitle != null && !sourceTitle.trim().isEmpty()) {
            intent.putExtra(EXTRA_SOURCE_TITLE, sourceTitle.trim());
        }
        return intent;
    }

    @NonNull
    public static ArrayList<SimpleGallery> extractRelated(@Nullable Intent intent) {
        if (intent == null) return new ArrayList<>();
        ArrayList<SimpleGallery> list;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list = intent.getParcelableArrayListExtra(EXTRA_RELATED, SimpleGallery.class);
        } else {
            list = getLegacyParcelableList(intent);
        }
        return list != null ? list : new ArrayList<>();
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private static ArrayList<SimpleGallery> getLegacyParcelableList(@NonNull Intent intent) {
        return intent.getParcelableArrayListExtra(EXTRA_RELATED);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_related_galleries);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        ActionBar actionBar = Objects.requireNonNull(getSupportActionBar());
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setDisplayShowTitleEnabled(true);
        actionBar.setTitle(R.string.related);

        String sourceTitle = getIntent().getStringExtra(EXTRA_SOURCE_TITLE);
        if (sourceTitle != null && !sourceTitle.isEmpty()) {
            actionBar.setSubtitle(sourceTitle);
        }
        Global.setTint(this, toolbar.getNavigationIcon());

        masterLayout = findViewById(R.id.master_layout);
        recycler = findViewById(R.id.recycler);
        TextView emptyView = findViewById(R.id.empty_state);

        ArrayList<SimpleGallery> related = extractRelated(getIntent());
        ListAdapter adapter = new ListAdapter(this);
        adapter.restartDataset(new ArrayList<>(related));
        recycler.setAdapter(adapter);
        changeLayout(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        Global.applyFastScroller(recycler);

        if (emptyView != null) {
            emptyView.setVisibility(related.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    protected int getPortraitColumnCount() {
        return Global.getColPortMain();
    }

    @Override
    protected int getLandscapeColumnCount() {
        return Global.getColLandMain();
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
