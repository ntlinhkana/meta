package com.maxwai.nclientv3.components.fragments;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.maxwai.nclientv3.ApiKeyActivity;
import com.maxwai.nclientv3.LoginActivity;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.SettingsActivity;
import com.maxwai.nclientv3.UserProfileActivity;
import com.maxwai.nclientv3.async.database.export.Manager;
import com.maxwai.nclientv3.components.views.GeneralPreferenceFragment;
import com.maxwai.nclientv3.loginapi.User;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ImageDownloadUtility;
import com.maxwai.nclientv3.utility.LogUtility;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Consolidated Settings Hub Tab Fragment hosted inside MainActivity's Single-Activity shell.
 * Hosts the Account/Profile Fluent card plus child GeneralPreferenceFragment (Library & Discovery,
 * Browsing & Feed with Default Home Sort + Feed Language Filter, Appearance, Storage, Privacy, Backup).
 */
public class SettingsTabFragment extends Fragment implements GeneralPreferenceFragment.SettingsHost {
    private static final String TAG_PREFS = "meta_settings_prefs";

    private GeneralPreferenceFragment prefFragment;
    private ActivityResultLauncher<String> copyLogsLauncher;
    private ActivityResultLauncher<Object> storageManagerLauncher;

    private final Login.UserListener userListener = user -> {
        if (isAdded()) requireActivity().runOnUiThread(this::bindAccountCard);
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

        Login.addUserListener(userListener);
        bindAccountCard();
    }

    public void onTabShown() {
        if (!isAdded()) return;
        Login.initLogin(requireContext());
        Login.ensureUserLoaded(requireContext());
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
}
