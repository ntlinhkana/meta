package com.maxwai.nclientv3;

import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.loginapi.User;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.Utility;

public class LoginActivity extends GeneralActivity {
    CookieWaiter waiter;
    WebView webView;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        webView = findViewById(R.id.webView);
        ImageButton closeBtn = findViewById(R.id.login_close);
        ImageButton reloadBtn = findViewById(R.id.login_reload);
        TextView hostLabel = findViewById(R.id.login_url_host);
        ProgressBar progressBar = findViewById(R.id.login_web_progress);

        String loginUrl = Utility.getBaseUrl() + "login/";
        String host = Uri.parse(loginUrl).getHost();
        if (host != null && !host.isEmpty()) {
            hostLabel.setText(host);
        }

        FluentMotion.attachPressScale(closeBtn, 0.92f);
        FluentMotion.attachPressScale(reloadBtn, 0.92f);
        closeBtn.setOnClickListener(v -> finish());
        reloadBtn.setOnClickListener(v -> webView.reload());

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    if (progressBar.getVisibility() != View.VISIBLE) {
                        progressBar.setVisibility(View.VISIBLE);
                    }
                    progressBar.setProgress(newProgress);
                }
            }
        });

        webView.loadUrl(loginUrl);
        waiter = new CookieWaiter();
        waiter.start();
    }

    @Override
    protected void onDestroy() {
        if (waiter != null && waiter.isAlive())
            waiter.interrupt();
        super.onDestroy();
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) finish();
        return super.onOptionsItemSelected(item);
    }

    class CookieWaiter extends Thread {
        @Override
        public void run() {
            CookieManager manager = CookieManager.getInstance();
            String cookies = "";
            while (cookies == null || !cookies.contains("access_token")) {
                Utility.threadSleep(100);
                if (isInterrupted()) return;
                cookies = manager.getCookie(Utility.getBaseUrl());
            }
            applyAllCookies(cookies);
            runOnUiThread(LoginActivity.this::finish);
        }

        private void applyAllCookies(String cookieString) {
            Login.importCookieHeader(LoginActivity.this, cookieString);
            User.createUser(LoginActivity.this, null);
            finish();
        }
    }
}
