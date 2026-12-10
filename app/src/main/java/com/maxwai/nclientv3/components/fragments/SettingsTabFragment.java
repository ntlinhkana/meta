package com.maxwai.nclientv3.components.fragments;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContract;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.documentfile.provider.DocumentFile;
import androidx.fragment.app.Fragment;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.maxwai.nclientv3.ApiKeyActivity;
import com.maxwai.nclientv3.LoginActivity;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.SettingsActivity;
import com.maxwai.nclientv3.UserProfileActivity;
import com.maxwai.nclientv3.components.views.GeneralPreferenceFragment;
import com.maxwai.nclientv3.loginapi.User;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.settings.SavedImageConfig;
import com.maxwai.nclientv3.settings.SettingsSearchIndex;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ImageDownloadUtility;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Consolidated Settings Hub Tab Fragment hosted inside MainActivity's Single-Activity shell.
 * Hosts the Account/Profile Fluent card, child GeneralPreferenceFragment, and contextual
 * inline Settings Search indexing all hub actions and XML preferences.
 */
public class SettingsTabFragment extends Fragment implements GeneralPreferenceFragment.SettingsHost {
    private static final String TAG_PREFS = "meta_settings_prefs";

    private GeneralPreferenceFragment prefFragment;
    private ActivityResultLauncher<String> copyLogsLauncher;
    private ActivityResultLauncher<Object> storageManagerLauncher;
    private ActivityResultLauncher<Uri> savedImageFolderLauncher;

    private ViewGroup headerContainer;
    private View searchBar;
    private EditText searchInput;
    private ImageButton searchClear;
    private View normalContent;
    private View searchResultsContainer;
    private View searchEmptyView;
    private SettingsSearchAdapter searchAdapter;
    private boolean searchOpen = false;

    private final Login.UserListener userListener = user -> {
        if (!isAdded()) return;
        androidx.fragment.app.FragmentActivity host = getActivity();
        if (host == null || host.isFinishing() || host.isDestroyed() || host.isChangingConfigurations()) return;
        host.runOnUiThread(() -> {
            if (isAdded() && !host.isFinishing() && !host.isDestroyed()) {
                bindAccountCard();
            }
        });
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        registerLaunchers();
    }

    private void registerLaunchers() {
        copyLogsLauncher = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("text/log") {
                @NonNull
                @Override
                public Intent createIntent(@NonNull Context context, @NonNull String input) {
                    Intent i = super.createIntent(context, input);
                    i.setType("text/log");
                    return i;
                }
            },
            selectedFile -> {
                if (selectedFile == null || !isAdded()) return;
                try {
                    Process process = Runtime.getRuntime().exec(new String[]{"logcat", "-d"});
                    try (OutputStream outputStream = requireContext().getContentResolver().openOutputStream(selectedFile);
                         Writer writer = new BufferedWriter(new OutputStreamWriter(outputStream));
                         BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                        String output = in.lines().collect(Collectors.joining("\n"));
                        writer.write(output);
                    }
                    Toast.makeText(requireContext(),
                        getString(process.exitValue() != 0 ? R.string.copy_logs_fail : R.string.export_finished),
                        Toast.LENGTH_SHORT).show();
                } catch (IOException e) {
                    LogUtility.e("Error getting logcat", e);
                    Toast.makeText(requireContext(), getString(R.string.copy_logs_fail), Toast.LENGTH_SHORT).show();
                }
            }
        );

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            storageManagerLauncher = registerForActivityResult(new ActivityResultContract<>() {
                @RequiresApi(api = Build.VERSION_CODES.R)
                @NonNull
                @Override
                public Intent createIntent(@NonNull Context context, Object input) {
                    Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    i.setData(Uri.parse("package:" + context.getPackageName()));
                    return i;
                }

                @Override
                public Object parseResult(int resultCode, @Nullable Intent intent) {
                    return null;
                }
            }, result -> {
                if (isAdded() && Global.isExternalStorageManager() && prefFragment != null) {
                    prefFragment.manageCustomPath();
                }
            });
        }

        savedImageFolderLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(),
            treeUri -> {
                if (treeUri == null || !isAdded()) return;
                int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                try {
                    requireContext().getContentResolver().takePersistableUriPermission(treeUri, flags);
                } catch (SecurityException ignored) {
                }
                DocumentFile doc = DocumentFile.fromTreeUri(requireContext(), treeUri);
                String label = doc != null ? doc.getName() : null;
                SavedImageConfig.setCustomSafFolder(requireContext(), treeUri, label);
                if (prefFragment != null) {
                    prefFragment.refreshSavedImageSummary();
                }
                Toast.makeText(
                    requireContext(),
                    getString(R.string.meta_storage_updated, SavedImageConfig.describeCurrentDestination(requireContext())),
                    Toast.LENGTH_SHORT
                ).show();
            }
        );
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_tab, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        prefFragment = (GeneralPreferenceFragment) getChildFragmentManager().findFragmentByTag(TAG_PREFS);
        if (prefFragment == null) {
            prefFragment = new GeneralPreferenceFragment();
            getChildFragmentManager().beginTransaction()
                .replace(R.id.settings_fragment_container, prefFragment, TAG_PREFS)
                .commitNow();
        }
        prefFragment.setHost(this);
        prefFragment.setType(SettingsActivity.Type.MAIN);

        setupSettingsSearch(view);

        Login.addUserListener(userListener);
        bindAccountCard();
    }

    private void setupSettingsSearch(@NonNull View root) {
        headerContainer = root.findViewById(R.id.meta_settings_header);
        searchBar = root.findViewById(R.id.meta_settings_search_bar);
        searchInput = root.findViewById(R.id.meta_settings_search_input);
        searchClear = root.findViewById(R.id.meta_settings_search_clear);
        normalContent = root.findViewById(R.id.meta_settings_normal_content);
        searchResultsContainer = root.findViewById(R.id.meta_settings_search_results_container);
        searchEmptyView = root.findViewById(R.id.meta_settings_search_empty);
        View closeBtn = root.findViewById(R.id.meta_settings_search_close);

        RecyclerView searchRecycler = root.findViewById(R.id.meta_settings_search_recycler);
        searchRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        searchAdapter = new SettingsSearchAdapter(this::handleSearchResultClick);
        searchRecycler.setAdapter(searchAdapter);

        FluentMotion.attachPressScale(closeBtn, 0.94f);
        FluentMotion.attachPressScale(searchClear, 0.90f);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String text = s == null ? "" : s.toString();
                searchClear.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                updateSearchResults(text);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard();
                return true;
            }
            return false;
        });

        searchClear.setOnClickListener(v -> {
            searchInput.setText("");
            searchInput.requestFocus();
        });

        closeBtn.setOnClickListener(v -> closeInlineSearch());
    }

    public void toggleInlineSearch() {
        if (!isAdded() || searchBar == null) return;
        if (searchOpen) {
            closeInlineSearch();
        } else {
            openInlineSearch();
        }
    }

    private void openInlineSearch() {
        if (!isAdded() || searchBar == null) return;
        searchOpen = true;
        animateHeaderTransition();
        searchBar.setVisibility(View.VISIBLE);
        updateSearchResults(searchInput.getText() == null ? "" : searchInput.getText().toString());
        crossFadeSearchOverlay(true);
        searchInput.requestFocus();
        searchInput.post(this::showKeyboard);
    }

    private void closeInlineSearch() {
        if (!isAdded() || searchBar == null) return;
        searchOpen = false;
        hideKeyboard();
        if (searchInput != null && searchInput.getText().length() > 0) {
            searchInput.setText("");
        }
        animateHeaderTransition();
        searchBar.setVisibility(View.GONE);
        crossFadeSearchOverlay(false);
    }

    private void animateHeaderTransition() {
        if (headerContainer == null || !FluentMotion.animatorsEnabled()) return;
        AutoTransition transition = new AutoTransition();
        transition.setDuration(180L);
        transition.setInterpolator(new FastOutSlowInInterpolator());
        TransitionManager.beginDelayedTransition(headerContainer, transition);
    }

    private void crossFadeSearchOverlay(boolean showResults) {
        if (searchResultsContainer == null || normalContent == null) return;
        searchResultsContainer.animate().cancel();
        if (!FluentMotion.animatorsEnabled()) {
            searchResultsContainer.setAlpha(showResults ? 1f : 0f);
            searchResultsContainer.setVisibility(showResults ? View.VISIBLE : View.GONE);
            normalContent.setVisibility(showResults ? View.INVISIBLE : View.VISIBLE);
            return;
        }
        if (showResults) {
            searchResultsContainer.setAlpha(0f);
            searchResultsContainer.setVisibility(View.VISIBLE);
            searchResultsContainer.animate()
                .alpha(1f)
                .setDuration(160L)
                .setInterpolator(new FastOutSlowInInterpolator())
                .withEndAction(() -> {
                    if (searchOpen && normalContent != null) {
                        normalContent.setVisibility(View.INVISIBLE);
                    }
                })
                .start();
        } else {
            normalContent.setVisibility(View.VISIBLE);
            searchResultsContainer.animate()
                .alpha(0f)
                .setDuration(140L)
                .setInterpolator(new FastOutSlowInInterpolator())
                .withEndAction(() -> {
                    if (!searchOpen && searchResultsContainer != null) {
                        searchResultsContainer.setVisibility(View.GONE);
                    }
                })
                .start();
        }
    }

    private void updateSearchResults(@NonNull String query) {
        if (searchAdapter == null) return;
        List<SettingsSearchIndex.Entry> matches = SettingsSearchIndex.search(query);
        searchAdapter.submit(matches);
        if (searchEmptyView != null) {
            searchEmptyView.setVisibility(matches.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void handleSearchResultClick(@NonNull SettingsSearchIndex.Entry entry) {
        closeInlineSearch();
        if (!isAdded()) return;
        switch (entry.target) {
            case ACCOUNT_LOGIN: {
                Class<?> dest = Login.getUser() != null ? UserProfileActivity.class : LoginActivity.class;
                startActivity(new Intent(requireContext(), dest));
                FluentMotion.applyChildOpenTransition(requireActivity());
                break;
            }
            case ACCOUNT_API_KEY: {
                startActivity(new Intent(requireContext(), ApiKeyActivity.class));
                FluentMotion.applyChildOpenTransition(requireActivity());
                break;
            }
            case COLUMN_SCREEN: {
                Global.markHomeSettingsDirty();
                Intent i = new Intent(requireContext(), SettingsActivity.class);
                i.putExtra(requireContext().getPackageName() + ".TYPE", SettingsActivity.Type.COLUMN.ordinal());
                if (!"col_screen".equals(entry.key)) {
                    i.putExtra(SettingsActivity.EXTRA_HIGHLIGHT_KEY, entry.key);
                }
                startActivity(i);
                FluentMotion.applyChildOpenTransition(requireActivity());
                break;
            }
            case DATA_SCREEN: {
                Intent i = new Intent(requireContext(), SettingsActivity.class);
                i.putExtra(requireContext().getPackageName() + ".TYPE", SettingsActivity.Type.DATA.ordinal());
                if (!"data_screen".equals(entry.key)) {
                    i.putExtra(SettingsActivity.EXTRA_HIGHLIGHT_KEY, entry.key);
                }
                startActivity(i);
                FluentMotion.applyChildOpenTransition(requireActivity());
                break;
            }
            case MAIN_PREFERENCE:
            default: {
                if (prefFragment != null) {
                    prefFragment.focusPreference(entry.key, true);
                }
                break;
            }
        }
    }

    private void showKeyboard() {
        if (!isAdded() || searchInput == null) return;
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        if (!isAdded() || searchInput == null) return;
        searchInput.clearFocus();
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
    }

    public boolean handleBackPressed() {
        if (searchOpen) {
            closeInlineSearch();
            return true;
        }
        return false;
    }

    public void onTabHidden() {
        hideKeyboard();
    }

    public void onTabShown() {
        if (!isAdded()) return;
        if (!ThemeHelper.isThemeRecreationWindowActive()) {
            Login.initLogin(requireContext());
            Login.ensureUserLoaded(requireContext());
        }
        bindAccountCard();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!isHidden()) onTabShown();
    }

    @Override
    public void onDestroyView() {
        Login.removeUserListener(userListener);
        super.onDestroyView();
    }

    private void bindAccountCard() {
        View root = getView();
        if (root == null || !isAdded()) return;
        ImageView avatar = root.findViewById(R.id.meta_account_avatar);
        TextView name = root.findViewById(R.id.meta_account_name);
        TextView subtitle = root.findViewById(R.id.meta_account_subtitle);
        MaterialButton primaryBtn = root.findViewById(R.id.meta_account_primary_btn);
        MaterialButton apiKeyBtn = root.findViewById(R.id.meta_account_apikey_btn);
        MaterialButton logoutBtn = root.findViewById(R.id.meta_account_logout_btn);

        FluentMotion.attachPressScale(primaryBtn);
        FluentMotion.attachPressScale(apiKeyBtn);
        FluentMotion.attachPressScale(logoutBtn);

        User user = Login.getUser();
        apiKeyBtn.setOnClickListener(v -> {
            startActivity(new Intent(requireContext(), ApiKeyActivity.class));
            FluentMotion.applyChildOpenTransition(requireActivity());
        });

        if (user != null) {
            name.setText(user.getUsername());
            subtitle.setText(R.string.meta_hub_account_signed_sub);
            if (user.getAvatarUrl() != null && !user.getAvatarUrl().isEmpty()) {
                avatar.setPadding(0, 0, 0, 0);
                ImageDownloadUtility.loadImage(requireActivity(), Uri.parse(user.getAvatarUrl()), avatar);
            } else {
                avatar.setImageResource(R.drawable.ic_person);
                Global.setTint(requireContext(), avatar.getDrawable());
            }
            primaryBtn.setText(R.string.meta_hub_profile);
            primaryBtn.setOnClickListener(v -> {
                startActivity(new Intent(requireContext(), UserProfileActivity.class));
                FluentMotion.applyChildOpenTransition(requireActivity());
            });
            logoutBtn.setVisibility(View.VISIBLE);
            logoutBtn.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireContext())
                .setIcon(R.drawable.ic_exit_to_app)
                .setTitle(R.string.logout)
                .setMessage(R.string.are_you_sure)
                .setPositiveButton(R.string.yes, (dialog, which) -> {
                    Login.logout();
                    bindAccountCard();
                })
                .setNegativeButton(R.string.no, null)
                .show());
        } else {
            name.setText(R.string.meta_hub_account_guest);
            subtitle.setText(R.string.meta_hub_account_guest_sub);
            avatar.setImageResource(R.drawable.ic_person);
            Global.setTint(requireContext(), avatar.getDrawable());
            primaryBtn.setText(R.string.login);
            primaryBtn.setOnClickListener(v -> {
                startActivity(new Intent(requireContext(), LoginActivity.class));
                FluentMotion.applyChildOpenTransition(requireActivity());
            });
            logoutBtn.setVisibility(View.GONE);
        }
    }

    @NonNull
    @Override
    public AppCompatActivity getHostActivity() {
        return (AppCompatActivity) requireActivity();
    }

    @Override
    public void importSettings() {
        Intent i = new Intent(requireContext(), SettingsActivity.class);
        i.putExtra(SettingsActivity.EXTRA_AUTO_IMPORT, true);
        startActivity(i);
        FluentMotion.applyChildOpenTransition(requireActivity());
    }

    @Override
    public void exportSettings() {
        Intent i = new Intent(requireContext(), SettingsActivity.class);
        i.putExtra(SettingsActivity.EXTRA_AUTO_EXPORT, true);
        startActivity(i);
        FluentMotion.applyChildOpenTransition(requireActivity());
    }

    @Override
    public void exportLogs() {
        String name = "Meta_Log_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".log";
        copyLogsLauncher.launch(name);
    }

    @Override
    public void requestStorageManager() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageManagerLauncher != null) {
            storageManagerLauncher.launch(null);
        }
    }

    @Override
    public void pickSavedImageFolder() {
        if (isAdded() && savedImageFolderLauncher != null) {
            savedImageFolderLauncher.launch(SavedImageConfig.getTreeUri(requireContext()));
        }
    }

    private interface OnResultClickListener {
        void onClick(@NonNull SettingsSearchIndex.Entry entry);
    }

    private static final class SettingsSearchAdapter extends RecyclerView.Adapter<SettingsSearchAdapter.VH> {
        private final List<SettingsSearchIndex.Entry> items = new ArrayList<>();
        private final OnResultClickListener clickListener;

        SettingsSearchAdapter(@NonNull OnResultClickListener clickListener) {
            this.clickListener = clickListener;
        }

        @android.annotation.SuppressLint("NotifyDataSetChanged")
        void submit(@NonNull List<SettingsSearchIndex.Entry> next) {
            items.clear();
            items.addAll(next);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_meta_settings_search_result, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            SettingsSearchIndex.Entry entry = items.get(position);
            holder.title.setText(entry.title);
            holder.section.setText(entry.section);
            holder.summary.setText(entry.summary);
            FluentMotion.attachPressScale(holder.itemView, 0.98f);
            holder.itemView.setOnClickListener(v -> clickListener.onClick(entry));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView section;
            final TextView summary;

            VH(@NonNull View itemView) {
                super(itemView);
                title = itemView.findViewById(R.id.meta_settings_result_title);
                section = itemView.findViewById(R.id.meta_settings_result_section);
                summary = itemView.findViewById(R.id.meta_settings_result_summary);
            }
        }
    }
}
