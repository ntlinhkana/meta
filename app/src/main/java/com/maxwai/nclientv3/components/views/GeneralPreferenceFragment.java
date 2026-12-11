package com.maxwai.nclientv3.components.views;

import static androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK;
import static androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.UiModeManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.JsonWriter;
import android.view.View;
import android.webkit.CookieManager;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.AppCompatAutoCompleteTextView;
import androidx.biometric.BiometricManager;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.os.LocaleListCompat;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.preference.SeekBarPreference;
import androidx.preference.TwoStatePreference;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.maxwai.nclientv3.BuildConfig;
import com.maxwai.nclientv3.CopyToClipboardActivity;
import com.maxwai.nclientv3.ApiKeyActivity;
import com.maxwai.nclientv3.HistoryActivity;
import com.maxwai.nclientv3.OnboardingActivity;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.SettingsActivity;
import com.maxwai.nclientv3.StatusManagerActivity;
import com.maxwai.nclientv3.StatusViewerActivity;
import com.maxwai.nclientv3.TagFilterActivity;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.enums.SortType;
import com.maxwai.nclientv3.async.MetadataFetcher;
import com.maxwai.nclientv3.async.VersionChecker;
import com.maxwai.nclientv3.components.activities.CrashApplication;
import com.maxwai.nclientv3.components.launcher.LauncherCalculator;
import com.maxwai.nclientv3.components.launcher.LauncherReal;
import com.maxwai.nclientv3.settings.AuthStore;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.settings.SavedImageConfig;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public class GeneralPreferenceFragment extends PreferenceFragmentCompat {
    public interface SettingsHost {
        @NonNull
        AppCompatActivity getHostActivity();

        void importSettings();

        void exportSettings();

        void exportLogs();

        void requestStorageManager();

        default void pickSavedImageFolder() {
        }
    }

    private SettingsHost host;
    private AppCompatActivity act;
    private SettingsActivity.Type currentType = SettingsActivity.Type.MAIN;
    private FluentPreferenceCardDecoration cardDecoration;

    public void setAct(SettingsActivity act) {
        setHost(new SettingsHost() {
            @NonNull
            @Override
            public AppCompatActivity getHostActivity() {
                return act;
            }

            @Override
            public void importSettings() {
                act.importSettings();
            }

            @Override
            public void exportSettings() {
                act.exportSettings();
            }

            @Override
            public void exportLogs() {
                act.exportLogs();
            }

            @Override
            public void requestStorageManager() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    act.requestStorageManager();
                }
            }

            @Override
            public void pickSavedImageFolder() {
                act.pickSavedImageFolder();
            }
        });
    }

    public void setHost(@NonNull SettingsHost host) {
        this.host = host;
        this.act = host.getHostActivity();
    }

    public void setType(SettingsActivity.Type type) {
        this.currentType = type;
        applyListStyling();
        if (getPreferenceScreen() != null && getPreferenceScreen().getPreferenceCount() > 0) {
            getPreferenceScreen().removeAll();
        }
        switch (type) {
            case MAIN:
                mainMenu();
                break;
            case COLUMN:
                columnMenu();
                break;
            case DATA:
                dataMenu();
                break;
        }
        if (cardDecoration != null) {
            cardDecoration.invalidateCache();
        }
    }

    private void applyListStyling() {
        RecyclerView listView = getListView();
        if (listView == null || !isAdded()) return;
        int padH = ThemeHelper.dp(requireContext(), 12);
        int padTop = ThemeHelper.dp(requireContext(), 4);
        int padBottom = ThemeHelper.dp(requireContext(), currentType == SettingsActivity.Type.MAIN ? 132 : 24);
        listView.setClipToPadding(false);
        listView.setVerticalScrollBarEnabled(false);
        listView.setPadding(padH, padTop, padH, padBottom);
    }

    @Override
    public void onViewCreated(@NonNull View view, @androidx.annotation.Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        setDivider(new ColorDrawable(Color.TRANSPARENT));
        setDividerHeight(0);
        applyListStyling();
        RecyclerView listView = getListView();
        if (listView != null) {
            if (cardDecoration != null) {
                listView.removeItemDecoration(cardDecoration);
            }
            cardDecoration = new FluentPreferenceCardDecoration(requireContext(), this::getPreferenceScreen);
            listView.addItemDecoration(cardDecoration);
            Global.applyFastScroller(listView);
        }
    }

    public void focusPreference(@NonNull String key, boolean activateIfSafe) {
        if (!isAdded()) return;
        Preference target = findPreference(key);
        if (target == null) return;
        scrollToPreference(key);
        RecyclerView listView = getListView();
        if (listView == null) return;
        listView.postDelayed(() -> {
            if (!isAdded()) return;
            RecyclerView.Adapter<?> adapter = listView.getAdapter();
            if (!(adapter instanceof PreferenceGroup.PreferencePositionCallback)) return;
            int position = ((PreferenceGroup.PreferencePositionCallback) adapter).getPreferenceAdapterPosition(key);
            if (position < 0) return;
            RecyclerView.ViewHolder vh = listView.findViewHolderForAdapterPosition(position);
            if (vh == null) {
                listView.scrollToPosition(position);
                listView.postDelayed(() -> highlightAndActivateRow(listView, position, target, activateIfSafe), 90L);
            } else {
                highlightAndActivateRow(listView, position, target, activateIfSafe);
            }
        }, 120L);
    }

    private void highlightAndActivateRow(
        @NonNull RecyclerView listView,
        int position,
        @NonNull Preference target,
        boolean activateIfSafe
    ) {
        if (!isAdded()) return;
        RecyclerView.ViewHolder vh = listView.findViewHolderForAdapterPosition(position);
        if (vh == null) return;
        View row = vh.itemView;
        pulseHighlightRow(row);
        boolean isInteractiveNonToggle = !(target instanceof TwoStatePreference) && !(target instanceof SeekBarPreference);
        if (activateIfSafe && isInteractiveNonToggle && target.isEnabled()) {
            row.postDelayed(() -> {
                if (isAdded() && row.isAttachedToWindow()) {
                    row.performClick();
                }
            }, 140L);
        }
    }

    private void pulseHighlightRow(@NonNull View row) {
        if (!isAdded() || !FluentMotion.animatorsEnabled()) return;
        int accent = ThemeHelper.resolveColor(requireContext(),
            androidx.appcompat.R.attr.colorPrimary, requireContext().getColor(R.color.colorPrimary));
        int peak = ColorUtils.setAlphaComponent(accent, ThemeHelper.isDarkThemeActive(requireContext()) ? 64 : 42);
        Drawable originalBackground = row.getBackground();
        ColorDrawable highlightDrawable = new ColorDrawable(peak);
        row.setBackground(highlightDrawable);
        ValueAnimator anim = ValueAnimator.ofObject(new ArgbEvaluator(), peak, Color.TRANSPARENT);
        anim.setDuration(820L);
        anim.setInterpolator(new FastOutSlowInInterpolator());
        anim.addUpdateListener(a -> highlightDrawable.setColor((Integer) a.getAnimatedValue()));
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                row.setBackground(originalBackground);
            }

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                row.setBackground(originalBackground);
            }
        });
        anim.start();
    }

    private void dataMenu() {
        addPreferencesFromResource(R.xml.settings_data);
        SeekBarPreference mobile = Objects.requireNonNull(findPreference(getString(R.string.key_mobile_usage)));
        SeekBarPreference wifi = Objects.requireNonNull(findPreference(getString(R.string.key_wifi_usage)));
        mobile.setOnPreferenceChangeListener((preference, newValue) -> {
            mobile.setTitle(getDataUsageString((Integer) newValue));
            return true;
        });
        wifi.setOnPreferenceChangeListener((preference, newValue) -> {
            wifi.setTitle(getDataUsageString((Integer) newValue));
            return true;
        });
        mobile.setTitle(getDataUsageString(mobile.getValue()));
        wifi.setTitle(getDataUsageString(wifi.getValue()));
        mobile.setUpdatesContinuously(true);
        wifi.setUpdatesContinuously(true);
    }

    private int getDataUsageString(int val) {
        switch (val) {
            case 0:
                return R.string.data_usage_no;
            case 1:
                return R.string.data_usage_thumb;
            case 2:
                return R.string.data_usage_full;
        }
        return R.string.data_usage_full;
    }

    private LocaleListCompat getLocaleListFromXml() {
        List<CharSequence> tagsList = new ArrayList<>();
        try {
            @SuppressLint("DiscouragedApi") int id = getResources().getIdentifier(
                "_generated_res_locale_config",
                "xml",
                requireContext().getPackageName()
            );
            XmlPullParser xpp = getResources().getXml(id);
            while (xpp.getEventType() != XmlPullParser.END_DOCUMENT) {
                if (xpp.getEventType() == XmlPullParser.START_TAG) {
                    if (Objects.equals(xpp.getName(), "locale")) {
                        tagsList.add(xpp.getAttributeValue(0));
                    }
                }
                xpp.next();
            }
        } catch (XmlPullParserException | IOException e) {
            LogUtility.w("Problem parsing locales xml", e);
        }
        return LocaleListCompat.forLanguageTags(tagsList.stream()
            .reduce((a, b) -> a + "," + b)
            .orElse("")
            .toString());
    }

    private void fillRoba() {
        LocaleListCompat setLocaleList = AppCompatDelegate.getApplicationLocales();
        Locale actualLocale = setLocaleList.isEmpty() ? Locale.ENGLISH : Objects.requireNonNull(setLocaleList.get(0));

        ListPreference preference = Objects.requireNonNull(findPreference(getString(R.string.preference_key_language)));
        LocaleListCompat localeList = getLocaleListFromXml();

        String[] languagesEntry = new String[localeList.size() + 1];
        String[] languagesNames = new String[localeList.size() + 1];
        languagesEntry[0] = getString(R.string.key_default_value);
        languagesNames[0] = Character.toUpperCase(getString(R.string.system_default).charAt(0))
            + getString(R.string.system_default).substring(1);
        for (int i = 0; i < localeList.size(); i++) {
            Locale locale = Objects.requireNonNull(localeList.get(i));
            languagesEntry[i + 1] = locale.toLanguageTag();
            languagesNames[i + 1] = Character.toUpperCase(locale.getDisplayName(actualLocale).charAt(0))
                + locale.getDisplayName(actualLocale).substring(1);
        }

        preference.setEntryValues(languagesEntry);
        preference.setEntries(languagesNames);

    }

    @SuppressLint("ApplySharedPref")
    private void mainMenu() {
        addPreferencesFromResource(R.xml.settings);

        fillRoba();

        {
            Preference hubTags = findPreference("meta_hub_tags");
            if (hubTags != null) {
                hubTags.setOnPreferenceClickListener(preference -> {
                    Global.markHomeSettingsDirty();
                    act.startActivity(new Intent(act, TagFilterActivity.class));
                    return true;
                });
            }
            Preference hubStatuses = findPreference("meta_hub_status_viewer");
            if (hubStatuses != null) {
                hubStatuses.setOnPreferenceClickListener(preference -> {
                    act.startActivity(new Intent(act, StatusViewerActivity.class));
                    return true;
                });
            }
            Preference hubHistory = findPreference("meta_hub_history");
            if (hubHistory != null) {
                hubHistory.setOnPreferenceClickListener(preference -> {
                    act.startActivity(new Intent(act, HistoryActivity.class));
                    return true;
                });
            }
        }

        {
            ListPreference defaultSortPref = findPreference(getString(R.string.preference_key_default_sort_type));
            if (defaultSortPref != null) {
                defaultSortPref.setValue(Global.getDefaultSortType().getPreferenceValue());
                defaultSortPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    SortType chosen = SortType.fromPreferenceValue(String.valueOf(newValue));
                    Global.updateDefaultSortType(act, chosen);
                    return true;
                });
            }
            ListPreference feedLangPref = findPreference(getString(R.string.preference_key_feed_language));
            if (feedLangPref != null) {
                Language currentLang = Global.getOnlyLanguage();
                if (currentLang == Language.UNKNOWN) currentLang = Language.ALL;
                feedLangPref.setValue(currentLang.name());
                feedLangPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    try {
                        Language chosen = Language.valueOf(String.valueOf(newValue));
                        Global.updateOnlyLanguage(act, chosen);
                        return true;
                    } catch (IllegalArgumentException ignored) {
                        return false;
                    }
                });
            }
            Preference runOnboarding = findPreference("meta_run_onboarding");
            if (runOnboarding != null) {
                runOnboarding.setOnPreferenceClickListener(preference -> {
                    Intent i = new Intent(act, OnboardingActivity.class);
                    i.putExtra(OnboardingActivity.EXTRA_FROM_SETTINGS, true);
                    act.startActivity(i);
                    FluentMotion.applyChildOpenTransition(act);
                    return true;
                });
            }
            Preference readingModePref = findPreference("meta_zoom_scroll_type");
            if (readingModePref != null) {
                CharSequence[] modeLabels = new CharSequence[]{
                    getString(R.string.meta_reading_mode_paged),
                    getString(R.string.meta_reading_mode_vertical),
                    getString(R.string.meta_reading_mode_webtoon)
                };
                int currentMode = Global.getZoomScrollType(act);
                readingModePref.setSummary(modeLabels[currentMode]);
                readingModePref.setOnPreferenceClickListener(preference -> {
                    int selected = Global.getZoomScrollType(act);
                    new MaterialAlertDialogBuilder(act)
                        .setTitle(R.string.meta_reading_mode_title)
                        .setSingleChoiceItems(modeLabels, selected, (dialog, which) -> {
                            Global.updateZoomScrollType(act, which);
                            readingModePref.setSummary(modeLabels[Math.max(0, Math.min(2, which))]);
                            dialog.dismiss();
                        })
                        .setNegativeButton(R.string.cancel, null)
                        .show();
                    return true;
                });
            }
            Preference useRtlPref = findPreference(getString(R.string.preference_key_use_rtl));
            if (useRtlPref != null) {
                useRtlPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    Global.updateUseRtl(act, Boolean.TRUE.equals(newValue));
                    return true;
                });
            }
        }

        for (int resId : new int[]{
            R.string.preference_key_title_type,
            R.string.preference_key_show_titles,
            R.string.preference_key_remove_ignored,
            R.string.key_ignore_tags,
            R.string.preference_key_use_account_tag
        }) {
            Preference pref = findPreference(getString(resId));
            if (pref != null) {
                pref.setOnPreferenceChangeListener((preference, newValue) -> {
                    Global.markHomeSettingsDirty();
                    return true;
                });
            }
        }

        {
            Preference apiKey = Objects.requireNonNull(findPreference(getString(R.string.preference_key_api_key)));
            updateApiKeySummary(apiKey);
            apiKey.setOnPreferenceClickListener(preference -> {
                Intent i = new Intent(act, ApiKeyActivity.class);
                act.runOnUiThread(() -> {
                    act.startActivity(i);
                    FluentMotion.applyChildOpenTransition(act);
                });
                return true;
            });
        }
        {
            Preference statusScreen = Objects.requireNonNull(findPreference(getString(R.string.preference_key_status_screen)));
            statusScreen.setOnPreferenceClickListener(preference -> {
                Intent i = new Intent(act, StatusManagerActivity.class);
                act.runOnUiThread(() -> act.startActivity(i));
                return false;
            });
        }
        {
            Preference colScreen = Objects.requireNonNull(findPreference(getString(R.string.preference_key_col_screen)));
            colScreen.setOnPreferenceClickListener(preference -> {
                Global.markHomeSettingsDirty();
                Intent i = new Intent(act, SettingsActivity.class);
                i.putExtra(act.getPackageName() + ".TYPE", SettingsActivity.Type.COLUMN.ordinal());
                act.runOnUiThread(() -> {
                    act.startActivity(i);
                    FluentMotion.applyChildOpenTransition(act);
                });
                return false;
            });
        }
        {
            Preference dataScreen = findPreference(getString(R.string.preference_key_data_screen));
            if (dataScreen != null) {
                dataScreen.setOnPreferenceClickListener(preference -> {
                    Intent i = new Intent(act, SettingsActivity.class);
                    i.putExtra(act.getPackageName() + ".TYPE", SettingsActivity.Type.DATA.ordinal());
                    act.runOnUiThread(() -> {
                        act.startActivity(i);
                        FluentMotion.applyChildOpenTransition(act);
                    });
                    return false;
                });
            }
            bindDataUsagePreference(
                findPreference(getString(R.string.key_wifi_usage)),
                getString(R.string.key_wifi_usage),
                R.string.wifi_data_usage_setting
            );
            bindDataUsagePreference(
                findPreference(getString(R.string.key_mobile_usage)),
                getString(R.string.key_mobile_usage),
                R.string.mobile_data_usage_setting
            );
        }
        {
            Preference fetchMetadata = Objects.requireNonNull(findPreference(getString(R.string.preference_key_fetch_metadata)));
            fetchMetadata.setVisible(Global.hasStoragePermission(act));
            fetchMetadata.setOnPreferenceClickListener(preference -> {
                new Thread(new MetadataFetcher(act)).start();
                return true;
            });
        }
        {
            Preference fakeIcon = Objects.requireNonNull(findPreference(getString(R.string.preference_key_fake_icon)));
            fakeIcon.setOnPreferenceChangeListener((preference, newValue) -> {
                PackageManager pm = act.getPackageManager();
                ComponentName name1 = new ComponentName(act, LauncherReal.class);
                ComponentName name2 = new ComponentName(act, LauncherCalculator.class);
                if ((boolean) newValue) {
                    changeLauncher(pm, name1, false);
                    changeLauncher(pm, name2, true);
                } else {
                    changeLauncher(pm, name1, true);
                    changeLauncher(pm, name2, false);
                }
                return true;
            });
        }
        {
            Preference useAccountTag = Objects.requireNonNull(findPreference(getString(R.string.preference_key_use_account_tag)));
            useAccountTag.setEnabled(Login.isLogged());
        }

        {
            ListPreference themeSelect = Objects.requireNonNull(findPreference(getString(R.string.preference_key_theme_select)));
            themeSelect.setValue(ThemeHelper.getEffectiveThemeValue(act));
            themeSelect.setOnPreferenceChangeListener((preference, newValue) -> {
                String newTheme = (String) newValue;
                String[] availableThemes = getResources().getStringArray(R.array.theme_data);
                if (availableThemes.length < 3 || Arrays.stream(availableThemes).noneMatch(newTheme::equals)) {
                    return false;
                }
                themeSelect.setValue(newTheme);
                ThemeHelper.applyThemeSwitch(act, newTheme);
                return false;
            });
        }
        {
            Preference hideMultitask = findPreference(getString(R.string.preference_key_hide_multitasking));
            if (hideMultitask != null) {
                hideMultitask.setOnPreferenceChangeListener((preference, newValue) -> {
                    boolean secure = Boolean.TRUE.equals(newValue);
                    if (secure) {
                        act.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    } else {
                        act.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    }
                    Global.initFromShared(act);
                    return true;
                });
            }
        }
        {
            Preference keyLanguage = Objects.requireNonNull(findPreference(getString(R.string.preference_key_language)));
            keyLanguage.setOnPreferenceChangeListener((preference, newValue) -> {
                LocaleListCompat newLocale;
                if (newValue.equals(getString(R.string.key_default_value))) {
                    newLocale = LocaleListCompat.getEmptyLocaleList();
                } else {
                    newLocale = LocaleListCompat.forLanguageTags((String) newValue);
                }
                ContextCompat.getMainExecutor(act).execute(() -> AppCompatDelegate.setApplicationLocales(newLocale));
                return true;
            });
        }
        {
            Preference enableBeta = Objects.requireNonNull(findPreference(getString(R.string.preference_key_enable_beta)));
            enableBeta.setOnPreferenceChangeListener((preference, newValue) -> {
                Global.setEnableBeta((Boolean) newValue);
                return true;
            });
        }
        {
            Preference hasCredentials = Objects.requireNonNull(findPreference(getString(R.string.preference_key_has_credentials)));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                hasCredentials.setOnPreferenceChangeListener((preference, newValue) -> {
                    if (newValue.equals(Boolean.TRUE)) {
                        BiometricManager biometricManager = BiometricManager.from(act);
                        switch (biometricManager.canAuthenticate(BIOMETRIC_WEAK | DEVICE_CREDENTIAL)) {
                            case BiometricManager.BIOMETRIC_SUCCESS:
                                break;
                            case BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED:
                                final Intent enrollIntent = new Intent(Settings.ACTION_BIOMETRIC_ENROLL);
                                enrollIntent.putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                                    BIOMETRIC_WEAK | DEVICE_CREDENTIAL);
                                startActivity(enrollIntent);
                            case BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE:
                            case BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE:
                            case BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED:
                            case BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED:
                            case BiometricManager.BIOMETRIC_STATUS_UNKNOWN:
                                return false;
                        }
                    }
                    return true;
                });
            } else {
                hasCredentials.setEnabled(false);
                hasCredentials.setSummary(R.string.setting_device_credentials_low_sdk);
            }
        }

        {
            Preference keyVersion = Objects.requireNonNull(findPreference(getString(R.string.preference_key_version)));
            keyVersion.setTitle(getString(R.string.app_version_format, BuildConfig.VERSION_NAME));
        }
        {
            ListPreference savePath = Objects.requireNonNull(findPreference(getString(R.string.preference_key_save_path)));
            initStoragePaths(savePath);
        }
        {
            Preference savedImgFolder = findPreference("meta_saved_image_folder");
            if (savedImgFolder != null) {
                refreshSavedImageSummary();
                savedImgFolder.setOnPreferenceClickListener(preference -> {
                    showSavedImageFolderDialog();
                    return true;
                });
            }
        }
        {
            double cacheSize = Global.recursiveSize(act.getCacheDir()) / ((double) (1 << 20));
            Preference cache = Objects.requireNonNull(findPreference(getString(R.string.preference_key_cache)));
            cache.setSummary(getString(R.string.cache_size_formatted, cacheSize));
            cache.setOnPreferenceClickListener(preference -> {
                FluentDialogs.showConfirmSheet(
                    act,
                    R.drawable.ic_delete,
                    R.string.clear_cache,
                    getString(R.string.meta_clear_cache_msg),
                    null,
                    R.string.clear_cache,
                    true,
                    () -> {
                        Global.recursiveDelete(act.getCacheDir());
                        act.runOnUiThread(() -> {
                            Toast.makeText(act, act.getString(R.string.cache_cleared), Toast.LENGTH_SHORT).show();
                            double cSize = Global.recursiveSize(act.getCacheDir()) / ((double) (1 << 20));
                            cache.setSummary(getString(R.string.cache_size_formatted, cSize));
                        });
                    }
                );
                return true;
            });
        }
        {
            Preference cookie = Objects.requireNonNull(findPreference(getString(R.string.preference_key_cookie)));
            cookie.setOnPreferenceClickListener(preference -> {
                Login.clearCookies(act);
                CookieManager.getInstance().removeAllCookies(null);
                return true;
            });
        }
        {
            Preference update = Objects.requireNonNull(findPreference(getString(R.string.preference_key_update)));
            update.setOnPreferenceClickListener(preference -> {
                new VersionChecker(act, false);
                return true;
            });
        }
        {
            Preference bug = Objects.requireNonNull(findPreference(getString(R.string.preference_key_bug)));
            bug.setOnPreferenceClickListener(preference -> {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ntlinhkana/meta/issues/new"));
                startActivity(i);
                return true;
            });
        }
        {
            Preference bug = Objects.requireNonNull(findPreference(getString(R.string.preference_key_copy_logs)));
            bug.setOnPreferenceClickListener(preference -> {
                host.exportLogs();
                return true;
            });
        }
        {
            Preference copySettings = Objects.requireNonNull(findPreference(getString(R.string.preference_key_copy_settings)));
            copySettings.setOnPreferenceClickListener(preference -> {
                try {
                    CopyToClipboardActivity.copyTextToClipboard(act, getDataSettings(act));
                } catch (IOException e) {
                    LogUtility.e("Error copying settings into clipboard", e);
                    Toast.makeText(act, R.string.clipboard_settings_error, Toast.LENGTH_SHORT).show();
                }
                return true;
            });
        }
        {
            Preference export = Objects.requireNonNull(findPreference(getString(R.string.preference_key_export)));
            export.setOnPreferenceClickListener(preference -> {
                host.exportSettings();
                return true;
            });
        }
        {
            Preference _import = Objects.requireNonNull(findPreference(getString(R.string.preference_key_import)));
            _import.setOnPreferenceClickListener(preference -> {
                host.importSettings();
                return true;
            });
        }

        {
            ListPreference mirror = Objects.requireNonNull(findPreference(getString(R.string.preference_key_site_mirror)));
            mirror.setSummary(
                act.getSharedPreferences("Settings", Context.MODE_PRIVATE)
                    .getString(getString(R.string.preference_key_site_mirror), Utility.ORIGINAL_URL)
            );
            mirror.setOnPreferenceChangeListener((preference, newValue) -> {
                preference.setSummary(newValue.toString());
                return true;
            });
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (act == null) return;
        Preference apiKey = findPreference(getString(R.string.preference_key_api_key));
        if (apiKey != null) updateApiKeySummary(apiKey);
        Preference useAccountTag = findPreference(getString(R.string.preference_key_use_account_tag));
        if (useAccountTag != null) useAccountTag.setEnabled(Login.isLogged());
        refreshSavedImageSummary();
    }

    private void bindDataUsagePreference(
        @androidx.annotation.Nullable Preference pref,
        @NonNull String prefKey,
        int titleRes
    ) {
        if (pref == null || act == null) return;
        SharedPreferences shared = act.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        int current = Math.max(0, Math.min(2, shared.getInt(prefKey, Global.DataUsageType.FULL.ordinal())));
        pref.setSummary(getDataUsageString(current));
        pref.setOnPreferenceClickListener(preference -> {
            int active = Math.max(0, Math.min(2, shared.getInt(prefKey, Global.DataUsageType.FULL.ordinal())));
            CharSequence[] labels = new CharSequence[]{
                getString(R.string.data_usage_no),
                getString(R.string.data_usage_thumb),
                getString(R.string.data_usage_full)
            };
            new MaterialAlertDialogBuilder(act)
                .setTitle(titleRes)
                .setSingleChoiceItems(labels, active, (dialog, which) -> {
                    int clamped = Math.max(0, Math.min(2, which));
                    shared.edit().putInt(prefKey, clamped).apply();
                    Global.initFromShared(act);
                    pref.setSummary(getDataUsageString(clamped));
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
            return true;
        });
    }

    public void refreshSavedImageSummary() {
        if (act == null || !isAdded()) return;
        Preference savedImgFolder = findPreference("meta_saved_image_folder");
        if (savedImgFolder != null) {
            savedImgFolder.setSummary(SavedImageConfig.describeCurrentDestination(act));
        }
    }

    private void showSavedImageFolderDialog() {
        if (act == null || !isAdded()) return;
        SavedImageConfig.Destination current = SavedImageConfig.getDestination(act);
        String customItem = SavedImageConfig.getTreeUri(act) != null
            ? getString(R.string.meta_saved_image_saf_pick) + " (" + SavedImageConfig.getTreeLabel(act) + ")"
            : getString(R.string.meta_saved_image_saf_pick);
        CharSequence[] options = new CharSequence[]{
            getString(R.string.meta_saved_image_public_title),
            customItem,
            getString(R.string.meta_saved_image_private_title)
        };
        int checked;
        switch (current) {
            case CUSTOM_SAF:
                checked = 1;
                break;
            case APP_PRIVATE:
                checked = 2;
                break;
            case PUBLIC_GALLERY:
            default:
                checked = 0;
                break;
        }
        new MaterialAlertDialogBuilder(act)
            .setTitle(R.string.meta_saved_image_folder_title)
            .setSingleChoiceItems(options, checked, (dialog, which) -> {
                dialog.dismiss();
                if (which == 0) {
                    SavedImageConfig.setDestination(act, SavedImageConfig.Destination.PUBLIC_GALLERY);
                    refreshSavedImageSummary();
                } else if (which == 1) {
                    host.pickSavedImageFolder();
                } else if (which == 2) {
                    SavedImageConfig.setDestination(act, SavedImageConfig.Destination.APP_PRIVATE);
                    refreshSavedImageSummary();
                }
            })
            .setNegativeButton(R.string.cancel, null)
            .show();
    }

    private void updateApiKeySummary(@NonNull Preference preference) {
        if (act == null) return;
        if (AuthStore.hasValidApiKey(act)) {
            preference.setSummary(R.string.setting_api_key_summary_valid);
        } else if (AuthStore.hasApiKey(act)) {
            preference.setSummary(R.string.setting_api_key_summary_invalid);
        } else {
            preference.setSummary(R.string.setting_api_key_summary_missing);
        }
    }

    public void manageCustomPath() {
        if (!Global.isExternalStorageManager()) {
            host.requestStorageManager();
            return;
        }
        final String key = getString(R.string.preference_key_save_path);
        Preference savePathPreference = Objects.requireNonNull(findPreference(key));
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(act);
        AppCompatAutoCompleteTextView edit = (AppCompatAutoCompleteTextView) View.inflate(act, R.layout.autocomplete_entry, null);
        edit.setHint(R.string.insert_path);
        builder.setView(edit);
        builder.setTitle(R.string.insert_path);
        builder.setPositiveButton(R.string.ok, (dialog, which) -> {
            String rawPath = edit.getText() == null ? "" : edit.getText().toString().trim();
            if (rawPath.isEmpty()) return;
            File candidate = new File(rawPath);
            boolean accessible = (candidate.exists() && candidate.isDirectory() && candidate.canRead())
                || (!candidate.exists() && candidate.mkdirs());
            if (!accessible) {
                Toast.makeText(act, getString(R.string.meta_storage_invalid, rawPath), Toast.LENGTH_LONG).show();
                return;
            }
            String normalizedPath = candidate.getAbsolutePath();
            act.getSharedPreferences("Settings", Context.MODE_PRIVATE).edit().putString(key, normalizedPath).apply();
            savePathPreference.setSummary(normalizedPath);
            Global.initStorage(act);
            Toast.makeText(act, getString(R.string.meta_storage_updated, normalizedPath), Toast.LENGTH_SHORT).show();
        }).setNegativeButton(R.string.cancel, null).show();
    }

    private void changeLauncher(PackageManager pm, ComponentName name, boolean enabled) {
        int enableState = enabled ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        pm.setComponentEnabledSetting(name, enableState, PackageManager.DONT_KILL_APP);
    }


    private void initStoragePaths(ListPreference storagePreference) {
        if (!Global.hasStoragePermission(act)) {
            storagePreference.setVisible(false);
            return;
        }
        List<File> files = Global.getUsableFolders(act);
        List<CharSequence> strings = new ArrayList<>(files.size() + 1);
        for (File f : files) {
            if (f != null)
                strings.add(f.getAbsolutePath());
        }
        strings.add(getString(R.string.custom_path));
        storagePreference.setEntries(strings.toArray(new CharSequence[0]));
        storagePreference.setEntryValues(strings.toArray(new CharSequence[0]));
        storagePreference.setSummary(
            act.getSharedPreferences("Settings", Context.MODE_PRIVATE)
                .getString(getString(R.string.preference_key_save_path), Global.MAINFOLDER.getParent())
        );
        storagePreference.setOnPreferenceChangeListener((preference, newValue) -> {
            String selected = newValue == null ? "" : newValue.toString();
            if (selected.equals(getString(R.string.custom_path))) {
                manageCustomPath();
                return false;
            }
            act.getSharedPreferences("Settings", Context.MODE_PRIVATE)
                .edit()
                .putString(getString(R.string.preference_key_save_path), selected)
                .apply();
            preference.setSummary(selected);
            Global.initStorage(act);
            Toast.makeText(act, getString(R.string.meta_storage_updated, selected), Toast.LENGTH_SHORT).show();
            return true;
        });
    }

    private String getDataSettings(Context context) throws IOException {
        String[] names = new String[]{"Settings", "ScrapedTags"};
        try (StringWriter sw = new StringWriter();
             JsonWriter writer = new JsonWriter(sw)) {
            writer.setIndent("\t");

            writer.beginObject();
            for (String name : names)
                processSharedFromName(writer, context, name);
            writer.endObject();

            writer.flush();
            String settings = sw.toString();
            LogUtility.d(settings);
            return settings;
        }
    }

    private void processSharedFromName(JsonWriter writer, Context context, String name) throws IOException {
        writer.name(name);
        writer.beginObject();
        SharedPreferences preferences = context.getSharedPreferences(name, 0);
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            writeEntry(writer, entry);
        }
        writer.endObject();
    }

    private void writeEntry(JsonWriter writer, Map.Entry<String, ?> entry) throws IOException {
        writer.name(entry.getKey());
        if (entry.getValue() instanceof Integer) writer.value((Integer) entry.getValue());
        else if (entry.getValue() instanceof Boolean) writer.value((Boolean) entry.getValue());
        else if (entry.getValue() instanceof String) writer.value((String) entry.getValue());
        else if (entry.getValue() instanceof Long) writer.value((Long) entry.getValue());
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        getPreferenceManager().setSharedPreferencesName("Settings");
    }

    private void columnMenu() {
        addPreferencesFromResource(R.xml.settings_column);
    }

}
