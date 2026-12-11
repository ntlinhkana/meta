package com.maxwai.nclientv3;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.settings.AuthStore;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import java.io.IOException;
import java.util.Objects;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;

public class ApiKeyActivity extends GeneralActivity {

    private MaterialCardView statusCard;
    private ImageView statusIcon;
    private TextView statusText;
    private View inputGroup;
    private EditText apiKeyInput;
    private ProgressBar progressBar;
    private MaterialButton openApiKeyPage;
    private MaterialButton clearApiKey;
    private MaterialButton validateApiKey;
    private boolean validationInFlight = false;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_api_key);
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        ActionBar actionBar = Objects.requireNonNull(getSupportActionBar());
        actionBar.setTitle(R.string.title_activity_api_key);
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setDisplayShowTitleEnabled(true);
        Global.setTint(this, toolbar.getNavigationIcon());

        statusCard = findViewById(R.id.api_key_status_card);
        statusIcon = findViewById(R.id.api_key_status_icon);
        statusText = findViewById(R.id.api_key_status_text);
        inputGroup = findViewById(R.id.api_key_input_group);
        apiKeyInput = findViewById(R.id.api_key_input);
        progressBar = findViewById(R.id.login_progress);
        openApiKeyPage = findViewById(R.id.open_api_key_page);
        clearApiKey = findViewById(R.id.clear_api_key);
        validateApiKey = findViewById(R.id.validate_api_key);

        FluentMotion.attachPressScale(openApiKeyPage, 0.97f);
        FluentMotion.attachPressScale(validateApiKey, 0.97f);
        FluentMotion.attachPressScale(clearApiKey, 0.97f);

        setInputVisible(true);
        openApiKeyPage.setOnClickListener(v -> openApiKeyPage());
        clearApiKey.setOnClickListener(v -> confirmClearApiKey());
        validateApiKey.setOnClickListener(v -> validateAndSaveApiKey());
        loadSavedApiKey();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadSavedApiKey();
    }

    private void openApiKeyPage() {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Utility.getBaseUrl() + "user/settings#apikeys")));
    }

    private void updateStatusBanner() {
        statusText.setText(getStatusMessage());
        int surface = ThemeHelper.resolveColor(this, R.attr.metaSurface, getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border));
        int accent = ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
        int danger = ThemeHelper.resolveColor(this, R.attr.metaDanger, getColor(R.color.meta_danger));
        int success = getColor(R.color.meta_success);
        boolean dark = ThemeHelper.isDarkThemeActive(this);

        if (AuthStore.hasValidApiKey(this)) {
            statusIcon.setImageResource(R.drawable.ic_check_circle);
            statusIcon.setImageTintList(ColorStateList.valueOf(success));
            statusCard.setCardBackgroundColor(ColorUtils.compositeColors(
                ColorUtils.setAlphaComponent(success, dark ? 38 : 22), surface));
            statusCard.setStrokeColor(ColorUtils.setAlphaComponent(success, 140));
        } else if (AuthStore.hasApiKey(this)) {
            statusIcon.setImageResource(R.drawable.ic_close);
            statusIcon.setImageTintList(ColorStateList.valueOf(danger));
            statusCard.setCardBackgroundColor(ColorUtils.compositeColors(
                ColorUtils.setAlphaComponent(danger, dark ? 40 : 22), surface));
            statusCard.setStrokeColor(ColorUtils.setAlphaComponent(danger, 150));
        } else {
            statusIcon.setImageResource(R.drawable.ic_help);
            statusIcon.setImageTintList(ColorStateList.valueOf(accent));
            statusCard.setCardBackgroundColor(surface);
            statusCard.setStrokeColor(border);
        }
    }

    private void setInputVisible(boolean visible) {
        inputGroup.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void setLoading(boolean loading) {
        validationInFlight = loading;
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        apiKeyInput.setEnabled(!loading);
        openApiKeyPage.setEnabled(!loading);
        boolean hasKey = AuthStore.hasApiKey(this);
        clearApiKey.setEnabled(!loading && hasKey);
        clearApiKey.setVisibility(hasKey ? View.VISIBLE : View.GONE);
        validateApiKey.setEnabled(!loading);
        updateStatusBanner();
    }

    private void loadSavedApiKey() {
        String apiKey = AuthStore.getApiKey(this);
        if (apiKey != null && !validationInFlight) {
            apiKeyInput.setText(apiKey);
        }
        boolean hasKey = AuthStore.hasApiKey(this);
        clearApiKey.setEnabled(!validationInFlight && hasKey);
        clearApiKey.setVisibility(hasKey ? View.VISIBLE : View.GONE);
        updateStatusBanner();
    }

    @NonNull
    private String getStatusMessage() {
        if (AuthStore.hasValidApiKey(this)) return getString(R.string.login_status_api_key_saved);
        if (AuthStore.hasApiKey(this)) return getString(R.string.login_status_api_key_invalid);
        return getString(R.string.login_api_key_intro_message);
    }

    private void confirmClearApiKey() {
        FluentDialogs.showConfirmSheet(
            this,
            R.drawable.ic_delete,
            R.string.meta_apikey_clear_title,
            getString(R.string.meta_apikey_clear_msg),
            null,
            R.string.remove_api_key,
            true,
            this::clearSavedApiKey
        );
    }

    private void clearSavedApiKey() {
        AuthStore.clear(this);
        apiKeyInput.setText("");
        clearApiKey.setEnabled(false);
        clearApiKey.setVisibility(View.GONE);
        updateStatusBanner();
        Toast.makeText(this, R.string.login_api_key_removed, Toast.LENGTH_SHORT).show();
    }

    private void validateAndSaveApiKey() {
        String apiKey = apiKeyInput.getText().toString().trim();
        if (apiKey.isEmpty()) {
            Toast.makeText(this, R.string.login_api_key_empty, Toast.LENGTH_SHORT).show();
            return;
        }

        setLoading(true);
        Request request = new Request.Builder()
            .url(Utility.getApiBaseUrl() + "favorites")
            .header("Authorization", "Key " + apiKey)
            .build();
        Global.getClient(this).newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                LogUtility.e("API key validation failed", e);
                runOnUiThread(() -> {
                    setLoading(false);
                    Toast.makeText(ApiKeyActivity.this, R.string.unable_to_connect_to_the_site, Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                try (response) {
                    if (response.isSuccessful()) {
                        AuthStore.saveApiKey(ApiKeyActivity.this, apiKey, true);
                        runOnUiThread(() -> {
                            setLoading(false);
                            Toast.makeText(ApiKeyActivity.this, R.string.login_api_key_saved, Toast.LENGTH_SHORT).show();
                            finish();
                        });
                        return;
                    }

                    LogUtility.w("API key validation rejected: " + response.code());
                    runOnUiThread(() -> {
                        setLoading(false);
                        Toast.makeText(ApiKeyActivity.this, R.string.login_api_key_invalid, Toast.LENGTH_SHORT).show();
                    });
                }
            }
        });
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
