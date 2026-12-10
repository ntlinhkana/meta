package com.maxwai.nclientv3.components;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import com.bumptech.glide.Glide;
import com.bumptech.glide.Registry;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.integration.okhttp3.OkHttpUrlLoader;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.module.AppGlideModule;
import com.franmontiel.persistentcookiejar.cache.SetCookieCache;
import com.franmontiel.persistentcookiejar.persistence.SharedPrefsCookiePersistor;
import com.maxwai.nclientv3.BuildConfig;

import java.io.InputStream;
import java.util.concurrent.TimeUnit;

import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/**
 * Custom Glide module providing a high-throughput, HTTP/2 pooled OkHttpClient
 * for concurrent cover/thumbnail and page image loading without being throttled
 * by OkHttp's default 5-per-host limit or Cloudflare UI mutexes.
 */
@GlideModule
public final class MetaGlideModule extends AppGlideModule {

    @Override
    public void registerComponents(@NonNull Context context, @NonNull Glide glide, @NonNull Registry registry) {
        Dispatcher dispatcher = new Dispatcher();
        dispatcher.setMaxRequests(96);
        dispatcher.setMaxRequestsPerHost(32);

        SharedPreferences loginPrefs = context.getApplicationContext().getSharedPreferences("Login", 0);
        String userAgent = "NClient/" + BuildConfig.VERSION_NAME + " (https://github.com/ILFforever/NClientV3)";

        OkHttpClient imageClient = new OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(new ConnectionPool(24, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .cookieJar(new CustomCookieJar(
                new SetCookieCache(),
                new SharedPrefsCookiePersistor(loginPrefs)
            ))
            .addInterceptor(chain -> {
                Request req = chain.request().newBuilder()
                    .header("User-Agent", userAgent)
                    .build();
                return chain.proceed(req);
            })
            .build();

        registry.replace(GlideUrl.class, InputStream.class, new OkHttpUrlLoader.Factory(imageClient));
    }

    @Override
    public boolean isManifestParsingEnabled() {
        return false;
    }
}
