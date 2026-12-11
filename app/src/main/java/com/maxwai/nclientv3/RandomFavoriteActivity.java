package com.maxwai.nclientv3;

import android.os.Bundle;

import androidx.annotation.Nullable;

import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.utility.FluentMotion;

/**
 * Thin compatibility trampoline forwarding Random Favorite launches directly
 * into GalleryActivity Random Favorite Mode.
 */
public class RandomFavoriteActivity extends GeneralActivity {
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startActivity(GalleryActivity.createRandomFavoriteIntent(this));
        FluentMotion.applyGalleryOpenTransition(this);
        finish();
    }
}
