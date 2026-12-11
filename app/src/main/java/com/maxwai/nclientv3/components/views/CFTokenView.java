package com.maxwai.nclientv3.components.views;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.components.CookieInterceptor;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.Utility;

public class CFTokenView {

    private final ViewGroup masterLayout;
    private final CFTokenWebView webView;

    public CFTokenView(ViewGroup masterLayout) {
        this.masterLayout = masterLayout;
        webView = masterLayout.findViewById(R.id.webView);
        Button button = masterLayout.findViewById(R.id.hideWebView);
        FluentMotion.attachPressScale(button, 0.94f);
        button.setOnClickListener(v -> CookieInterceptor.hideWebView());

        View reload = masterLayout.findViewById(R.id.reloadWebView);
        if (reload != null) {
            FluentMotion.attachPressScale(reload, 0.92f);
            reload.setOnClickListener(v -> webView.reload());
        }
        TextView hostSubtitle = masterLayout.findViewById(R.id.cf_host_subtitle);
        if (hostSubtitle != null) {
            String host = Uri.parse(Utility.getBaseUrl()).getHost();
            hostSubtitle.setText(host != null ? host : Utility.ORIGINAL_URL);
        }
    }

    public CFTokenWebView getWebView() {
        return webView;
    }

    public void setVisibility(int visible) {
        masterLayout.setVisibility(visible);
    }

    public void post(Runnable o) {
        masterLayout.post(o);
    }

    public static class CFTokenWebView extends WebView {
        public CFTokenWebView(@NonNull Context context) {
            super(context);
            init();
        }

        public CFTokenWebView(@NonNull Context context, @Nullable @org.jetbrains.annotations.Nullable AttributeSet attrs) {
            super(context, attrs);
            init();
        }

        public CFTokenWebView(@NonNull Context context, @Nullable @org.jetbrains.annotations.Nullable AttributeSet attrs, int defStyleAttr) {
            super(context, attrs, defStyleAttr);
            init();
        }

        private void init() {
            forceAcceptCookies();
            applyWebViewSettings();
        }

        private void forceAcceptCookies() {
            CookieManager.getInstance().setAcceptCookie(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true);
        }

        @SuppressLint("SetJavaScriptEnabled")
        private void applyWebViewSettings() {
            setWebChromeClient(new WebChromeClient());
            setWebViewClient(new WebViewClient());
            WebSettings webSettings = getSettings();
            webSettings.setJavaScriptEnabled(true);
            webSettings.setDomStorageEnabled(true);
            webSettings.setUseWideViewPort(true);
            webSettings.setLoadWithOverviewMode(true);
            webSettings.setCacheMode(WebSettings.LOAD_DEFAULT);
            webSettings.setSupportZoom(true);
            webSettings.setBuiltInZoomControls(true);
            webSettings.setDisplayZoomControls(false);
            webSettings.setAllowContentAccess(true);
        }
    }
}
