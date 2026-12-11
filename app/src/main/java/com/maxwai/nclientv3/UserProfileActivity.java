package com.maxwai.nclientv3;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.maxwai.nclientv3.adapters.RecentCommentAdapter;
import com.maxwai.nclientv3.adapters.RecentFavoriteAdapter;
import com.maxwai.nclientv3.api.InspectorV3;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.users.UserProfile;
import com.maxwai.nclientv3.api.users.UserProfileFetcher;
import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.components.views.FluentEmptyStateView;
import com.maxwai.nclientv3.loginapi.User;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ImageDownloadUtility;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.util.Date;
import java.util.List;
import java.util.Objects;

public class UserProfileActivity extends GeneralActivity {
    public static final String EXTRA_USER_ID = ".USERID";
    public static final String EXTRA_SLUG = ".SLUG";
    public static final String EXTRA_USERNAME = ".USERNAME";

    private int userId;
    private String slug;
    private ImageView avatar;
    private TextView username;
    private TextView joined;
    private TextView staffBadge;
    private TextView aboutTitle;
    private View aboutCard;
    private TextView about;
    private TextView favoriteTagsTitle;
    private TextView favoritesTitle;
    private TextView commentsTitle;
    private ChipGroup favoriteTags;
    private RecyclerView recentFavorites;
    private RecyclerView recentComments;
    private ProgressBar progress;
    private View scroller;
    private FluentEmptyStateView errorState;

    public static void start(@NonNull android.content.Context context, int userId, String slug, String username) {
        if (userId <= 0 || slug == null || slug.isEmpty()) return;
        Intent intent = new Intent(context, UserProfileActivity.class);
        intent.putExtra(context.getPackageName() + EXTRA_USER_ID, userId);
        intent.putExtra(context.getPackageName() + EXTRA_SLUG, slug);
        intent.putExtra(context.getPackageName() + EXTRA_USERNAME, username);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_user_profile);

        userId = getIntent().getIntExtra(getPackageName() + EXTRA_USER_ID, -1);
        slug = getIntent().getStringExtra(getPackageName() + EXTRA_SLUG);
        String initialName = getIntent().getStringExtra(getPackageName() + EXTRA_USERNAME);
        if (userId <= 0 || slug == null || slug.isEmpty()) {
            User current = Login.getUser();
            if (current != null && current.getId() > 0 && current.getCodename() != null && !current.getCodename().isEmpty()) {
                userId = current.getId();
                slug = current.getCodename();
                initialName = current.getUsername();
            } else {
                finish();
                return;
            }
        }

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        ActionBar actionBar = Objects.requireNonNull(getSupportActionBar());
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setTitle(R.string.user_profile);
        Global.setTint(this, toolbar.getNavigationIcon());

        findViews();
        if (initialName != null) {
            username.setText(initialName);
            ImageDownloadUtility.loadAvatar(this, null, initialName, avatar);
        }

        recentFavorites.setLayoutManager(
            new LinearLayoutManager(this, RecyclerView.HORIZONTAL, false));
        recentComments.setLayoutManager(new LinearLayoutManager(this));

        if (errorState != null) {
            errorState.configure(
                R.drawable.ic_person,
                R.string.unable_to_load_profile,
                R.string.meta_profile_error_sub,
                R.string.retry,
                v -> fetchProfile()
            );
        }

        fetchProfile();
    }

    private void fetchProfile() {
        if (errorState != null) errorState.setVisibleAnimated(false);
        if (scroller != null) scroller.setVisibility(View.VISIBLE);
        if (progress != null) progress.setVisibility(View.VISIBLE);
        new UserProfileFetcher(userId, slug, new UserProfileFetcher.Response() {
            @Override
            public void onSuccess(@NonNull UserProfile profile) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        bind(profile);
                    }
                });
            }

            @Override
            public void onFailure(Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progress.setVisibility(View.GONE);
                    if (scroller != null) scroller.setVisibility(View.GONE);
                    if (errorState != null) errorState.setVisibleAnimated(true);
                });
            }
        }).start();
    }

    private void findViews() {
        scroller = findViewById(R.id.scroller);
        avatar = findViewById(R.id.avatar);
        username = findViewById(R.id.username);
        joined = findViewById(R.id.joined);
        staffBadge = findViewById(R.id.staff_badge);
        aboutTitle = findViewById(R.id.about_title);
        aboutCard = findViewById(R.id.about_card);
        about = findViewById(R.id.about);
        favoriteTagsTitle = findViewById(R.id.favorite_tags_title);
        favoriteTags = findViewById(R.id.favorite_tags);
        favoritesTitle = findViewById(R.id.recent_favorites_title);
        recentFavorites = findViewById(R.id.recent_favorites);
        commentsTitle = findViewById(R.id.recent_comments_title);
        recentComments = findViewById(R.id.recent_comments);
        progress = findViewById(R.id.progress);
        errorState = findViewById(R.id.error_state);
    }

    private void bind(@NonNull UserProfile profile) {
        progress.setVisibility(View.GONE);
        if (errorState != null) errorState.setVisibleAnimated(false);
        if (scroller != null) scroller.setVisibility(View.VISIBLE);

        username.setText(profile.getUsername());
        staffBadge.setVisibility(profile.isStaff() || profile.isSuperuser() ? View.VISIBLE : View.GONE);
        bindJoinDate(profile.getDateJoined());

        Uri avatarUrl = profile.getAvatarUrl();
        ImageDownloadUtility.loadAvatar(this, avatarUrl, profile.getUsername(), avatar);

        bindAbout(profile.getAbout());
        bindFavoriteTags(profile.getFavoriteTags());
        bindRecentFavorites(profile.getRecentFavorites());
        bindRecentComments(profile.getRecentComments());
    }

    private void bindJoinDate(Date dateJoined) {
        if (dateJoined == null) {
            joined.setVisibility(View.GONE);
            return;
        }
        CharSequence relative = DateUtils.getRelativeTimeSpanString(
            dateJoined.getTime(), System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS);
        String absolute = android.text.format.DateFormat.getDateFormat(this).format(dateJoined);
        joined.setText(getString(R.string.joined_format, relative, absolute));
        joined.setVisibility(View.VISIBLE);
    }

    private void bindAbout(String text) {
        boolean has = text != null && !text.trim().isEmpty();
        aboutTitle.setVisibility(has ? View.VISIBLE : View.GONE);
        if (aboutCard != null) aboutCard.setVisibility(has ? View.VISIBLE : View.GONE);
        if (has) about.setText(text.trim());
    }

    private void bindFavoriteTags(List<String> tags) {
        favoriteTags.removeAllViews();
        boolean has = tags != null && !tags.isEmpty();
        favoriteTagsTitle.setVisibility(has ? View.VISIBLE : View.GONE);
        favoriteTags.setVisibility(has ? View.VISIBLE : View.GONE);
        if (!has) return;
        int surface = ThemeHelper.resolveColor(this, R.attr.metaSurface, getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border));
        int textPrimary = ThemeHelper.resolveColor(this, R.attr.metaTextPrimary, getColor(R.color.meta_text_primary));
        for (String tag : tags) {
            Chip chip = new Chip(this);
            chip.setText(tag);
            chip.setClickable(false);
            chip.setCheckable(false);
            chip.setChipBackgroundColor(ColorStateList.valueOf(surface));
            chip.setChipStrokeColor(ColorStateList.valueOf(border));
            chip.setChipStrokeWidth(ThemeHelper.dp(this, 1));
            chip.setTextColor(textPrimary);
            chip.setTextSize(12.5f);
            chip.setEnsureMinTouchTargetSize(false);
            favoriteTags.addView(chip);
        }
    }

    private void bindRecentFavorites(List<UserProfile.RecentFavorite> favorites) {
        boolean has = favorites != null && !favorites.isEmpty();
        favoritesTitle.setVisibility(View.VISIBLE);
        recentFavorites.setVisibility(has ? View.VISIBLE : View.GONE);
        if (!has) {
            favoritesTitle.setText(R.string.no_recent_favorites);
            return;
        }
        favoritesTitle.setText(R.string.recent_favorites);
        recentFavorites.setAdapter(new RecentFavoriteAdapter(this, favorites, this::openGallery));
    }

    private void bindRecentComments(List<UserProfile.RecentComment> comments) {
        boolean has = comments != null && !comments.isEmpty();
        commentsTitle.setVisibility(View.VISIBLE);
        recentComments.setVisibility(has ? View.VISIBLE : View.GONE);
        if (!has) {
            commentsTitle.setText(R.string.no_recent_comments);
            return;
        }
        commentsTitle.setText(R.string.recent_comments);
        recentComments.setAdapter(new RecentCommentAdapter(this, comments, this::openGallery));
    }

    private void openGallery(int galleryId) {
        InspectorV3.galleryInspector(this, galleryId, new InspectorV3.DefaultInspectorResponse() {
            @Override
            public void onSuccess(List<GenericGallery> galleries) {
                if (galleries.isEmpty()) {
                    onFailure(null);
                    return;
                }
                Intent intent = new Intent(UserProfileActivity.this, GalleryActivity.class);
                intent.putExtra(getPackageName() + ".GALLERY", galleries.get(0));
                runOnUiThread(() -> {
                    startActivity(intent);
                    FluentMotion.applyGalleryOpenTransition(UserProfileActivity.this);
                });
            }

            @Override
            public void onFailure(Exception e) {
                runOnUiThread(() -> Toast.makeText(UserProfileActivity.this,
                    R.string.unable_to_connect_to_the_site, Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
