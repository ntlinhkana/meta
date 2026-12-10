package com.maxwai.nclientv3;

import android.os.Bundle;

import androidx.annotation.Nullable;

import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.utility.FluentMotion;

/**
 * Thin trampoline preserving incoming /random deep links by routing directly
 * into GalleryActivity's Random-to-Detail experience.
 */
public class RandomActivity extends GeneralActivity {
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startActivity(GalleryActivity.createRandomIntent(this));
        FluentMotion.applyGalleryOpenTransition(this);
        finish();
    }
}
