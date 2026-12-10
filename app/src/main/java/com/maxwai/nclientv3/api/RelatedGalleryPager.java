package com.maxwai.nclientv3.api;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.components.TagList;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.Utility;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Lazy, rate-limit-safe multi-tier pager for Related Galleries.
 * Seeds official gallery.getRelated() first, then lazily cascades through tag-weighted
 * /api/v2/search tiers sorted by popularity to deliver 4+ rich, deduplicated pages (~100+ items).
 */
public final class RelatedGalleryPager {
    private static final int PAGE_TARGET_SIZE = 24;
    private static final int MAX_REQUESTS_PER_BATCH = 2;
    private static final long INTER_REQUEST_SPACING_MS = 150L;

    public static final class PageResult {
        @NonNull
        public final List<SimpleGallery> items;
        public final boolean hasMore;
        public final boolean rateLimited;
        public final boolean failed;

        public PageResult(@NonNull List<SimpleGallery> items, boolean hasMore, boolean rateLimited, boolean failed) {
            this.items = items;
            this.hasMore = hasMore;
            this.rateLimited = rateLimited;
            this.failed = failed;
        }
    }

    private static final RelatedQueryPlanner.CandidateAdapter<SimpleGallery> SIMPLE_ADAPTER =
        new RelatedQueryPlanner.CandidateAdapter<>() {
            @Override
            public int getId(@NonNull SimpleGallery item) {
                return item.getId();
            }

            @Nullable
            @Override
            public Language getLanguage(@NonNull SimpleGallery item) {
                return item.getLanguage();
            }

            @Nullable
            @Override
            public Collection<Tag> getTags(@NonNull SimpleGallery item) {
                TagList list = item.getTags();
                return list == null ? null : list.getAllTagsList();
            }
        };

    private final Context appContext;
    private final List<SimpleGallery> officialSeed;
    private final RelatedQueryPlanner.Plan plan;
    private final boolean removeAvoided;
    private final Set<Integer> seenIds = new HashSet<>();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile Call activeCall;

    private boolean officialEmitted = false;
    private int currentTierIndex = 0;
    private int currentTierPage = 1;
    private boolean exhausted = false;

    public RelatedGalleryPager(
        @NonNull Context context,
        int sourceGalleryId,
        @Nullable List<SimpleGallery> officialSeed,
        @Nullable List<Tag> sourceTags,
        @Nullable Language sourceLanguage
    ) {
        this.appContext = context.getApplicationContext();
        this.officialSeed = officialSeed == null ? new ArrayList<>() : new ArrayList<>(officialSeed);
        this.removeAvoided = Global.removeAvoidedGalleries();
        this.seenIds.add(sourceGalleryId);

        List<Tag> avoided = new ArrayList<>();
        if (removeAvoided) {
            avoided.addAll(Queries.TagTable.getAllStatus(TagStatus.AVOIDED));
        }
        avoided.addAll(Queries.TagTable.getAllOnlineBlacklisted());

        this.plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId,
            sourceTags,
            sourceLanguage,
            Global.getOnlyLanguage(),
            avoided
        );
        if (plan.tiers.isEmpty() && this.officialSeed.isEmpty()) {
            exhausted = true;
        }
    }

    public boolean isExhausted() {
        return exhausted;
    }

    public int getTierCount() {
        return plan.tiers.size();
    }

    public void cancel() {
        cancelled.set(true);
        Call call = activeCall;
        if (call != null) {
            call.cancel();
        }
    }

    @NonNull
    public synchronized PageResult loadNextPage() {
        if (cancelled.get() || exhausted) {
            return new PageResult(new ArrayList<>(), false, false, false);
        }

        List<SimpleGallery> pageItems = new ArrayList<>(PAGE_TARGET_SIZE);

        if (!officialEmitted) {
            officialEmitted = true;
            for (SimpleGallery g : officialSeed) {
                if (g == null) continue;
                int id = g.getId();
                if (id > 0 && id != plan.sourceGalleryId && seenIds.add(id)) {
                    pageItems.add(g);
                }
            }
        }

        int requestsIssued = 0;
        boolean rateLimited = false;
        boolean failed = false;

        while (!cancelled.get()
            && pageItems.size() < PAGE_TARGET_SIZE
            && requestsIssued < MAX_REQUESTS_PER_BATCH
            && currentTierIndex < plan.tiers.size()) {

            if (requestsIssued > 0) {
                try {
                    Thread.sleep(INTER_REQUEST_SPACING_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            RelatedQueryPlanner.QueryTier tier = plan.tiers.get(currentTierIndex);
            FetchResponse resp = fetchTierPage(tier, currentTierPage);
            requestsIssued++;

            if (cancelled.get()) {
                break;
            }
            if (resp.rateLimited) {
                rateLimited = true;
                break;
            }
            if (resp.failed) {
                failed = true;
                break;
            }

            List<SimpleGallery> ranked = RelatedQueryPlanner.filterAndRankCandidates(
                plan,
                resp.items,
                seenIds,
                removeAvoided,
                SIMPLE_ADAPTER
            );
            pageItems.addAll(ranked);

            if (currentTierPage >= resp.numPages || currentTierPage >= tier.maxPages || resp.items.isEmpty()) {
                currentTierIndex++;
                currentTierPage = 1;
            } else {
                currentTierPage++;
            }
        }

        if (currentTierIndex >= plan.tiers.size() && officialEmitted) {
            exhausted = true;
        }

        boolean hasMore = !exhausted && !cancelled.get();
        return new PageResult(pageItems, hasMore, rateLimited, failed);
    }

    @NonNull
    private FetchResponse fetchTierPage(@NonNull RelatedQueryPlanner.QueryTier tier, int page) {
        String encodedQuery;
        try {
            encodedQuery = URLEncoder.encode(tier.query, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            encodedQuery = tier.query;
        }
        String url = Utility.getBaseUrl()
            + "api/v2/search?query=" + encodedQuery
            + "&page=" + page
            + "&sort=popular";

        Request request = new Request.Builder().url(url).build();
        Call call = Global.getClient(appContext).newCall(request);
        activeCall = call;

        try (Response response = call.execute()) {
            int code = response.code();
            if (code == 429) {
                LogUtility.w("RelatedGalleryPager rate limited on tier " + tier.tierNumber + " page " + page);
                return FetchResponse.rateLimited();
            }
            if (code != 200) {
                LogUtility.w("RelatedGalleryPager HTTP " + code + " on " + url);
                return FetchResponse.failed();
            }
            ResponseBody body = response.body();
            if (body == null) {
                return FetchResponse.failed();
            }
            String jsonStr = body.string();
            JSONObject root = new JSONObject(jsonStr);
            int numPages = Math.max(0, root.optInt("num_pages", 0));
            JSONArray resultArr = root.optJSONArray("result");
            List<SimpleGallery> parsed = new ArrayList<>();
            if (resultArr != null) {
                for (int i = 0; i < resultArr.length(); i++) {
                    JSONObject obj = resultArr.optJSONObject(i);
                    if (obj == null) continue;
                    try {
                        parsed.add(SimpleGallery.fromV2ListItem(appContext, obj));
                    } catch (Exception itemErr) {
                        LogUtility.w("RelatedGalleryPager skipped malformed item", itemErr);
                    }
                }
            }
            return new FetchResponse(parsed, numPages, false, false);
        } catch (IOException e) {
            if (cancelled.get()) {
                return new FetchResponse(new ArrayList<>(), 0, false, false);
            }
            LogUtility.w("RelatedGalleryPager network error", e);
            return FetchResponse.failed();
        } catch (Exception e) {
            LogUtility.e("RelatedGalleryPager parse error", e);
            return FetchResponse.failed();
        } finally {
            activeCall = null;
        }
    }

    private static final class FetchResponse {
        final List<SimpleGallery> items;
        final int numPages;
        final boolean rateLimited;
        final boolean failed;

        FetchResponse(List<SimpleGallery> items, int numPages, boolean rateLimited, boolean failed) {
            this.items = items;
            this.numPages = numPages;
            this.rateLimited = rateLimited;
            this.failed = failed;
        }

        static FetchResponse rateLimited() {
            return new FetchResponse(new ArrayList<>(), 0, true, false);
        }

        static FetchResponse failed() {
            return new FetchResponse(new ArrayList<>(), 0, false, true);
        }
    }
}
