package com.maxwai.nclientv3.loginapi;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.utility.Utility;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.IOException;
import java.util.Objects;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class User {
    private final String username, codename, avatarUrl;
    private final int id;

    private User(String username, String id, String codename, String avatarUrl) {
        this.username = username;
        this.id = Integer.parseInt(id);
        this.codename = codename;
        this.avatarUrl = avatarUrl;
    }

    public static void createUser(@NonNull Context context, @Nullable final CreateUser createUser) {
        createUser(context, createUser, null);
    }

    public static void createUser(
        @NonNull Context context,
        @Nullable final CreateUser createUser,
        @Nullable final Runnable onComplete
    ) {
        if (Login.BASE_HTTP_URL == null) {
            if (onComplete != null) onComplete.run();
            return;
        }
        Global.getClient(context).newCall(new Request.Builder().url(Login.BASE_HTTP_URL).build()).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                if (onComplete != null) onComplete.run();
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                try (Response resp = response) {
                    ResponseBody body = resp.body();
                    if (!resp.isSuccessful() || body == null) {
                        return;
                    }
                    User parsed = null;
                    Document doc = Jsoup.parse(body.byteStream(), null, Utility.getBaseUrl());
                    Elements usernameElements = doc.select("span.username");
                    if (!usernameElements.isEmpty()) {
                        Element span = usernameElements.first();
                        Element link = Objects.requireNonNull(span).parent();
                        if (link != null) {
                            String username = span.text().trim();
                            String href = link.attr("href");
                            String[] parts = href.split("/");
                            if (parts.length >= 4) {
                                Element avatar = link.selectFirst("img.nav-avatar");
                                String avatarUrl = avatar != null ? avatar.attr("src") : null;
                                parsed = new User(username, parts[2], parts[3], avatarUrl);
                            }
                        }
                    }
                    if (parsed != null) {
                        Login.updateUser(parsed);
                    }
                    if (createUser != null) createUser.onCreateUser(Login.getUser());
                } catch (Exception ignored) {
                } finally {
                    if (onComplete != null) onComplete.run();
                }
            }
        });
    }

    @NonNull
    @Override
    public String toString() {
        return username + '(' + id + '/' + codename + ')';
    }

    public String getUsername() {
        return username;
    }

    public int getId() {
        return id;
    }

    public String getCodename() {
        return codename;
    }

    public String getAvatarUrl() {
        return Utility.normalizeImageHost(avatarUrl);
    }

    public interface CreateUser {
        void onCreateUser(User user);
    }
}
