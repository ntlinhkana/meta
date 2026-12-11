package com.maxwai.nclientv3.api;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.components.TagList;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;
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
 * Seeds official gallery.getRelated() first (fetching /api/v2/galleries/{id}?include=related
 * on demand when opened from an offline LocalGallery without bundled seeds or .nomedia tags),
 * then lazily cascades through tag-weighted /api/v2/search tiers sorted by popularity.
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
    private final int sourceGalleryId;
    private final List<SimpleGallery> officialSeed;
    private final List<Tag> sourceTags;
    private final List<Tag> avoidedTags;
    private Language sourceLanguage;
    private RelatedQueryPlanner.Plan plan;
    private final boolean removeAvoided;
    private final Set<Integer> seenIds = new HashSet<>();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile Call activeCall;

    private boolean onlineSeedAttempted = false;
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
        this.sourceGalleryId = sourceGalleryId;
        this.officialSeed = officialSeed == null ? new ArrayList<>() : new ArrayList<>(officialSeed);
        this.sourceTags = sourceTags == null ? new ArrayList<>() : new ArrayList<>(sourceTags);
        this.sourceLanguage = sourceLanguage == null ? Language.UNKNOWN : sourceLanguage;
        this.removeAvoided = Global.removeAvoidedGalleries();
        this.seenIds.add(sourceGalleryId);

        this.avoidedTags = new ArrayList<>();
        if (removeAvoided) {
            this.avoidedTags.addAll(Queries.TagTable.getAllStatus(TagStatus.AVOIDED));
        }
        this.avoidedTags.addAll(Queries.TagTable.getAllOnlineBlacklisted());

        this.plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId,
            this.sourceTags,
            this.sourceLanguage,
            Global.getOnlyLanguage(),
            this.avoidedTags
        );
        boolean canFetchOnlineSeed = this.officialSeed.isEmpty() && this.sourceGalleryId > 0;
        if (plan.tiers.isEmpty() && this.officialSeed.isEmpty() && !canFetchOnlineSeed) {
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
        int requestsIssued = 0;
        boolean rateLimited = false;
        boolean failed = false;

        if (!onlineSeedAttempted && officialSeed.isEmpty() && sourceGalleryId > 0) {
            onlineSeedAttempted = true;
            OnlineSeedResult seedResult = fetchOnlineSeed(sourceGalleryId);
            requestsIssued++;
            if (cancelled.get()) {
                return new PageResult(new ArrayList<>(), false, false, false);
            }
            if (seedResult.rateLimited) {
                onlineSeedAttempted = false;
                rateLimited = true;
            } else if (seedResult.failed) {
                onlineSeedAttempted = false;
                failed = true;
            } else {
                officialSeed.addAll(seedResult.related);
                if (sourceTags.isEmpty() && !seedResult.tags.isEmpty()) {
                    sourceTags.addAll(seedResult.tags);
                    if (sourceLanguage == Language.UNKNOWN) {
                        TagList tl = new TagList();
                        tl.addTags(sourceTags);
                        sourceLanguage = Gallery.loadLanguage(tl);
                    }
                    this.plan = RelatedQueryPlanner.buildPlan(
                        sourceGalleryId,
                        sourceTags,
                        sourceLanguage,
                        Global.getOnlyLanguage(),
                        avoidedTags
                    );
                }
            }
        }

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

        while (!cancelled.get()
            && !rateLimited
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

        if (currentTierIndex >= plan.tiers.size() && officialEmitted && !rateLimited && (!failed || !pageItems.isEmpty())) {
            exhausted = true;
        }

        boolean hasMore = !exhausted && !cancelled.get();
        return new PageResult(pageItems, hasMore, rateLimited, failed);
    }

    @Nullable
    public static Tag buildTagFromFields(int id, @Nullable String typeStr, @Nullable String name, int count) {
        if (typeStr == null || name == null) return null;
        String cleanName = name.trim();
        String cleanType = typeStr.trim();
        TagType type = TagType.typeByName(cleanType);
        if (cleanName.isEmpty() || type == TagType.UNKNOWN) return null;
        return new Tag(cleanName, Math.max(0, count), id, type, TagStatus.DEFAULT);
    }

    @NonNull
    public static List<Tag> parseTagsFromV2DetailJson(@NonNull JSONObject root) {
        List<Tag> tags = new ArrayList<>();
        JSONArray tagsArr = root.optJSONArray("tags");
        if (tagsArr == null) return tags;
        for (int i = 0; i < tagsArr.length(); i++) {
            JSONObject obj = tagsArr.optJSONObject(i);
            if (obj == null) continue;
            Tag parsed = buildTagFromFields(
                obj.optInt("id", 0),
                obj.optString("type", ""),
                obj.optString("name", ""),
                obj.optInt("count", 0)
            );
            if (parsed != null) {
                tags.add(parsed);
            }
        }
        return tags;
    }

    @NonNull
    private OnlineSeedResult fetchOnlineSeed(int galleryId) {
        String url = Utility.getBaseUrl() + "api/v2/galleries/" + galleryId + "?include=related";
        Request request = new Request.Builder().url(url).build();
        Call call = Global.getClient(appContext).newCall(request);
        activeCall = call;
        try (Response response = call.execute()) {
            int code = response.code();
            if (code == 429) {
                return OnlineSeedResult.rateLimited();
            }
            if (code != 200) {
                LogUtility.w("RelatedGalleryPager online seed HTTP " + code + " on " + url);
                return OnlineSeedResult.failed();
            }
            ResponseBody body = response.body();
            if (body == null) {
                return OnlineSeedResult.failed();
            }
            JSONObject root = new JSONObject(body.string());
            List<SimpleGallery> related = new ArrayList<>();
            JSONArray relatedArr = root.optJSONArray("related");
            if (relatedArr != null) {
                for (int i = 0; i < relatedArr.length(); i++) {
                    JSONObject obj = relatedArr.optJSONObject(i);
                    if (obj == null) continue;
                    try {
                        related.add(SimpleGallery.fromV2ListItem(appContext, obj));
                    } catch (Exception itemErr) {
                        LogUtility.w("RelatedGalleryPager skipped malformed seed item", itemErr);
                    }
                }
            }
            List<Tag> extractedTags = parseTagsFromV2DetailJson(root);
            return new OnlineSeedResult(related, extractedTags, false, false);
        } catch (IOException e) {
            if (cancelled.get()) {
                return new OnlineSeedResult(new ArrayList<>(), new ArrayList<>(), false, false);
            }
            LogUtility.w("RelatedGalleryPager online seed network error", e);
            return OnlineSeedResult.failed();
        } catch (Exception e) {
            LogUtility.e("RelatedGalleryPager online seed parse error", e);
            return OnlineSeedResult.failed();
        } finally {
            activeCall = null;
        }
    }

    private static final class OnlineSeedResult {
        final List<SimpleGallery> related;
        final List<Tag> tags;
        final boolean rateLimited;
        final boolean failed;

        OnlineSeedResult(List<SimpleGallery> related, List<Tag> tags, boolean rateLimited, boolean failed) {
            this.related = related;
            this.tags = tags;
            this.rateLimited = rateLimited;
            this.failed = failed;
        }

        static OnlineSeedResult rateLimited() {
            return new OnlineSeedResult(new ArrayList<>(), new ArrayList<>(), true, false);
        }

        static OnlineSeedResult failed() {
            return new OnlineSeedResult(new ArrayList<>(), new ArrayList<>(), false, true);
        }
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
