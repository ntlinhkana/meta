package com.maxwai.nclientv3.adapters;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.SparseIntArray;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.maxwai.nclientv3.CopyToClipboardActivity;
import com.maxwai.nclientv3.GalleryActivity;
import com.maxwai.nclientv3.MainActivity;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.api.SimpleGallery;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.GalleryData;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.components.TagList;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.enums.SpecialTagIds;
import com.maxwai.nclientv3.api.enums.TagType;
import com.maxwai.nclientv3.api.local.LocalGallery;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.components.status.Status;
import com.maxwai.nclientv3.components.status.StatusManager;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.files.GalleryFolder;
import com.maxwai.nclientv3.github.chrisbanes.photoview.PhotoView;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.GalleryDownloadTileState;
import com.maxwai.nclientv3.utility.GalleryTagClassifier;
import com.maxwai.nclientv3.utility.ImageDownloadUtility;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.PageImageSaver;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;
import com.maxwai.nclientv3.utility.network.NetworkUtil;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class GalleryAdapter extends RecyclerView.Adapter<GalleryAdapter.ViewHolder> {
    private static final Object PAYLOAD_LIVE_META = new Object();
    private static final Object PAYLOAD_DOWNLOAD_STATE = new Object();
    private static final int[] TAG_NAMES = {
        R.string.unknown,
        R.string.tag_parody_gallery,
        R.string.tag_character_gallery,
        R.string.tag_tag_gallery,
        R.string.tag_artist_gallery,
        R.string.tag_group_gallery,
        R.string.tag_language_gallery,
        R.string.tag_category_gallery,
    };

    private final SparseIntArray angles = new SparseIntArray();
    private final GalleryActivity context;
    private final GenericGallery gallery;

    @Nullable
    private final String precomputedCreator;
    @DrawableRes
    private final int precomputedFlagRes;
    private final int relatedCount;

    @Nullable
    private GalleryFolder directory;
    private Policy policy;
    private int colCount;
    private int resumePage = -1;
    @Nullable
    private Status currentStatus;
    @NonNull
    private GalleryDownloadTileState downloadState;

    public GalleryAdapter(GalleryActivity cont, GenericGallery gallery, int colCount) {
        this.context = cont;
        this.gallery = gallery;
        setColCount(colCount);

        if (gallery instanceof LocalGallery) {
            this.directory = gallery.getGalleryFolder();
            this.downloadState = GalleryDownloadTileState.saved(gallery.getPageCount());
        } else {
            this.downloadState = GalleryDownloadTileState.idle();
        }
        TagList tags = GalleryCardBinder.extractTags(gallery);
        this.precomputedCreator = GalleryTagClassifier.resolveArtistOrGroup(tags);
        Language lang = GalleryCardBinder.extractLanguage(gallery, tags);
        this.precomputedFlagRes = GalleryCardBinder.resolveFlagDrawable(lang);
        if (!gallery.isLocal() && gallery instanceof Gallery) {
            Gallery g = (Gallery) gallery;
            this.relatedCount = g.isRelatedLoaded() ? g.getRelated().size() : 0;
        } else {
            this.relatedCount = 0;
        }
        LogUtility.d("Max maxSize: " + gallery.getMaxSize() + ", min maxSize: " + gallery.getMinSize());
    }

    public void updateAsyncMeta(
        int resumePage,
        @Nullable Status status,
        @Nullable GalleryFolder folder,
        @NonNull GalleryDownloadTileState downloadState
    ) {
        this.resumePage = resumePage;
        this.currentStatus = status;
        this.directory = folder;
        this.downloadState = downloadState;
        notifyItemChanged(0, PAYLOAD_LIVE_META);
    }

    public void updateDownloadState(@NonNull GalleryDownloadTileState state) {
        if (state.equals(this.downloadState)) return;
        this.downloadState = state;
        notifyItemChanged(0, PAYLOAD_DOWNLOAD_STATE);
    }

    public void updateResumePage(int resumePage) {
        this.resumePage = resumePage;
        notifyItemChanged(0, PAYLOAD_LIVE_META);
    }

    public Type positionToType(int pos) {
        if (pos == 0) return Type.TAG;
        if (pos > gallery.getPageCount()) return Type.RELATED;
        return Type.PAGE;
    }

    public void setColCount(int colCount) {
        this.colCount = colCount;
        this.policy = (colCount == 1) ? Policy.FULL : Policy.PROPORTION;
    }

    public void prefetchPreviewRange(int startPos, int endPos) {
        if (gallery.isLocal() || !(gallery instanceof Gallery)) return;
        Gallery online = (Gallery) gallery;
        int maxPage = online.getPageCount();
        for (int pos = startPos; pos <= endPos && pos <= maxPage; pos++) {
            int pageIdx = pos - 1;
            if (pageIdx < 0) continue;
            File localFile = directory == null ? null : directory.getPage(pos);
            if (localFile != null && localFile.exists()) continue;
            ImageDownloadUtility.preloadPreview(context, online.getLowPage(pageIdx));
        }
    }

    @Nullable
    public GalleryFolder getDirectory() {
        return directory;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int id;
        Type type = Type.values()[viewType];
        switch (type) {
            case TAG:
                id = R.layout.tags_layout;
                break;
            case PAGE:
                id = (policy == Policy.FULL) ? R.layout.image_void_full : R.layout.image_void_static;
                break;
            case RELATED:
            default:
                id = R.layout.related_recycler;
                break;
        }
        return new ViewHolder(LayoutInflater.from(parent.getContext()).inflate(id, parent, false), type);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && positionToType(holder.getBindingAdapterPosition()) == Type.TAG) {
            if (payloads.contains(PAYLOAD_LIVE_META)) {
                bindLiveHeaderState(holder.master);
            } else if (payloads.contains(PAYLOAD_DOWNLOAD_STATE)) {
                bindDownloadTileState(holder.master);
            } else {
                bindLiveHeaderState(holder.master);
            }
            return;
        }
        super.onBindViewHolder(holder, position, payloads);
    }

    @Override
    public void onBindViewHolder(@NonNull final ViewHolder holder, int position) {
        switch (positionToType(holder.getBindingAdapterPosition())) {
            case TAG:
                loadHeaderLayout(holder);
                break;
            case PAGE:
                loadPageLayout(holder);
                break;
            case RELATED:
                loadRelatedLayout(holder);
                break;
        }
    }


    private void loadHeaderLayout(@NonNull ViewHolder holder) {
        View root = holder.master;

        ImageView heroCover = root.findViewById(R.id.gallery_hero_cover);
        View coverCard = root.findViewById(R.id.gallery_hero_cover_card);
        if (heroCover != null) {
            if (gallery instanceof LocalGallery) {
                LocalGallery local = (LocalGallery) gallery;
                ImageDownloadUtility.loadImage(context, local.getPage(local.getMin()), heroCover);
            } else if (gallery instanceof Gallery) {
                ImageDownloadUtility.loadImage(context, ((Gallery) gallery).getCover(), heroCover);
            }
        }
        if (coverCard != null) {
            FluentMotion.attachPressScale(coverCard, 0.97f);
            coverCard.setOnClickListener(v -> context.startReaderAtPage(1));
        }

        TextView fullTitleView = root.findViewById(R.id.gallery_full_title);
        if (fullTitleView != null) {
            String fullTitle = gallery.getTitle();
            fullTitleView.setText(fullTitle);
            fullTitleView.setOnLongClickListener(v -> {
                CopyToClipboardActivity.copyTextToClipboard(context, fullTitle);
                Toast.makeText(context, R.string.title_copied_to_clipboard, Toast.LENGTH_SHORT).show();
                return true;
            });
        }

        View creatorRow = root.findViewById(R.id.gallery_creator_row);
        ImageView flagView = root.findViewById(R.id.gallery_flag_icon);
        TextView creatorView = root.findViewById(R.id.gallery_creator);
        boolean hasFlag = precomputedFlagRes != 0;
        boolean hasCreator = precomputedCreator != null && !precomputedCreator.isEmpty();
        if (flagView != null) {
            if (hasFlag) {
                flagView.setImageResource(precomputedFlagRes);
                flagView.setVisibility(View.VISIBLE);
            } else {
                flagView.setVisibility(View.GONE);
            }
        }
        if (creatorView != null) {
            creatorView.setText(hasCreator ? precomputedCreator : "");
            creatorView.setVisibility(hasCreator ? View.VISIBLE : View.GONE);
        }
        if (creatorRow != null) {
            creatorRow.setVisibility((hasFlag || hasCreator) ? View.VISIBLE : View.GONE);
        }

        View idPill = root.findViewById(R.id.gallery_id_pill);
        TextView idText = root.findViewById(R.id.id_num);
        if (gallery.getId() > 0 && gallery.getId() != SpecialTagIds.INVALID_ID) {
            String idStr = Integer.toString(gallery.getId());
            if (idText != null) idText.setText("#" + idStr);
            if (idPill != null) {
                idPill.setVisibility(View.VISIBLE);
                FluentMotion.attachPressScale(idPill, 0.95f);
                idPill.setOnClickListener(v -> {
                    CopyToClipboardActivity.copyTextToClipboard(context, idStr);
                    Toast.makeText(context, R.string.id_copied_to_clipboard, Toast.LENGTH_SHORT).show();
                });
            }
        } else if (idPill != null) {
            idPill.setVisibility(View.GONE);
        }

        bindStats(root);

        View readCta = root.findViewById(R.id.gallery_read_cta);
        if (readCta != null) {
            readCta.setBackground(ThemeHelper.createMonetGradientDrawable(context, ThemeHelper.dp(context, 12), false));
            FluentMotion.attachPressScale(readCta, 0.97f);
            ImageView ctaIcon = root.findViewById(R.id.gallery_read_cta_icon);
            if (ctaIcon != null) {
                ctaIcon.setColorFilter(ThemeHelper.resolveColor(context,
                    com.google.android.material.R.attr.colorOnPrimary, Color.WHITE));
            }
        }
        View startFirstBtn = root.findViewById(R.id.gallery_start_first_btn);
        if (startFirstBtn != null) {
            FluentMotion.attachPressScale(startFirstBtn, 0.95f);
            startFirstBtn.setOnClickListener(v -> context.startReaderAtPage(1));
        }

        bindActionTiles(root);
        bindLiveHeaderState(root);

        bindTagsSection(root);

        bindPagesHeaderAndColSwitcher(root);
    }

    private void bindStats(@NonNull View root) {
        TextView pagesTv = root.findViewById(R.id.page_count);
        TextView favTv = root.findViewById(R.id.favorite_count);
        TextView dateTv = root.findViewById(R.id.upload_date);
        View statsCard = root.findViewById(R.id.gallery_stats_card);

        if (pagesTv != null) pagesTv.setText(Integer.toString(Math.max(0, gallery.getPageCount())));
        if (gallery.hasGalleryData()) {
            GalleryData data = gallery.getGalleryData();
            if (favTv != null) favTv.setText(GalleryTagClassifier.formatCompactCount(data.getFavoriteCount()));
            if (dateTv != null) {
                DateFormat df = android.text.format.DateFormat.getMediumDateFormat(context);
                dateTv.setText(data.getUploadDate() != null ? df.format(data.getUploadDate()) : "—");
            }
            if (statsCard != null) statsCard.setVisibility(View.VISIBLE);
        } else {
            if (favTv != null) favTv.setText("—");
            if (dateTv != null) dateTv.setText("—");
        }
    }

    private void bindActionTiles(@NonNull View root) {
        View dlTile = root.findViewById(R.id.action_download);
        View relatedTile = root.findViewById(R.id.action_related);
        TextView relatedLabel = root.findViewById(R.id.action_related_label);
        View commentsTile = root.findViewById(R.id.action_comments);
        View bookmarkTile = root.findViewById(R.id.action_bookmark);
        View shareTile = root.findViewById(R.id.action_share);
        View statusPill = root.findViewById(R.id.gallery_status_pill);

        boolean hasValidId = gallery.isValid() && gallery.getId() > 0;

        if (dlTile != null) {
            FluentMotion.attachPressScale(dlTile, 0.95f);
            dlTile.setEnabled(hasValidId);
            dlTile.setAlpha(hasValidId ? 1f : 0.45f);
            dlTile.setOnClickListener(v -> context.onDownloadTileClicked());
            dlTile.setOnLongClickListener(v -> context.onDownloadTileLongClicked());
        }

        if (relatedTile != null) {
            FluentMotion.attachPressScale(relatedTile, 0.95f);
            relatedTile.setEnabled(hasValidId);
            relatedTile.setAlpha(hasValidId ? 1f : 0.4f);
            if (relatedLabel != null) {
                relatedLabel.setText(R.string.meta_gallery_action_related);
            }
            relatedTile.setOnClickListener(v -> context.openRelatedGalleries());
        }

        if (commentsTile != null) {
            FluentMotion.attachPressScale(commentsTile, 0.95f);
            commentsTile.setEnabled(hasValidId);
            commentsTile.setAlpha(hasValidId ? 1f : 0.4f);
            commentsTile.setOnClickListener(v -> context.openComments());
        }

        if (bookmarkTile != null) {
            boolean canBookmark = gallery.getId() > 0;
            FluentMotion.attachPressScale(bookmarkTile, 0.95f);
            bookmarkTile.setEnabled(canBookmark);
            bookmarkTile.setAlpha(canBookmark ? 1f : 0.4f);
            bookmarkTile.setOnClickListener(v -> context.toggleBookmark());
        }

        if (shareTile != null) {
            FluentMotion.attachPressScale(shareTile, 0.95f);
            shareTile.setEnabled(hasValidId);
            shareTile.setAlpha(hasValidId ? 1f : 0.4f);
            shareTile.setOnClickListener(v -> context.shareCurrentGallery());
        }

        if (statusPill != null) {
            FluentMotion.attachPressScale(statusPill, 0.95f);
            statusPill.setOnClickListener(v -> context.openStatusPicker());
        }
    }

    /**
     * Rebinds live mutable metadata (resume bookmark, reading status, saved offline state)
     * without recreating the tag chips or page grid.
     */
    private void bindLiveHeaderState(@NonNull View root) {
        int totalPages = Math.max(1, gallery.getPageCount());
        boolean hasBookmark = resumePage > 0 && resumePage <= totalPages;

        View readCta = root.findViewById(R.id.gallery_read_cta);
        TextView readLabel = root.findViewById(R.id.gallery_read_cta_label);
        ProgressBar resumeBar = root.findViewById(R.id.gallery_resume_progress);
        View startFirstBtn = root.findViewById(R.id.gallery_start_first_btn);

        if (readLabel != null) {
            readLabel.setText(hasBookmark
                ? context.getString(R.string.meta_gallery_resume_reading, resumePage, totalPages)
                : context.getString(R.string.meta_gallery_start_reading, totalPages));
        }
        if (resumeBar != null) {
            if (hasBookmark) {
                resumeBar.setVisibility(View.VISIBLE);
                resumeBar.setProgress(Math.round((resumePage * 100f) / totalPages));
            } else {
                resumeBar.setVisibility(View.GONE);
            }
        }
        if (startFirstBtn != null) {
            startFirstBtn.setVisibility(hasBookmark ? View.VISIBLE : View.GONE);
        }
        if (readCta != null) {
            readCta.setOnClickListener(v -> context.startReaderAtPage(hasBookmark ? resumePage : 1));
        }

        ImageView bmIcon = root.findViewById(R.id.action_bookmark_icon);
        TextView bmLabel = root.findViewById(R.id.action_bookmark_label);
        int accent = ThemeHelper.resolveColor(context, androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        int iconColor = ThemeHelper.resolveColor(context, R.attr.metaIcon, context.getColor(R.color.meta_icon));
        int textSec = ThemeHelper.resolveColor(context, R.attr.metaTextSecondary, context.getColor(R.color.meta_text_secondary));
        if (bmIcon != null) {
            bmIcon.setImageResource(hasBookmark ? R.drawable.ic_bookmark : R.drawable.ic_bookmark_border);
            bmIcon.setColorFilter(hasBookmark ? accent : iconColor);
        }
        if (bmLabel != null) {
            bmLabel.setText(hasBookmark
                ? context.getString(R.string.meta_gallery_action_bookmarked_page, resumePage)
                : context.getString(R.string.meta_gallery_action_bookmark));
            bmLabel.setTextColor(hasBookmark ? accent : textSec);
        }

        bindDownloadTileState(root);

        View statusBar = root.findViewById(R.id.gallery_status_bar);
        View statusDot = root.findViewById(R.id.gallery_status_dot);
        TextView statusLabel = root.findViewById(R.id.gallery_status_label);
        boolean hasActiveStatus = currentStatus != null
            && currentStatus.name != null
            && !StatusManager.DEFAULT_STATUS.equals(currentStatus.name)
            && currentStatus.color != 0;
        if (statusBar != null) {
            if (hasActiveStatus) {
                statusBar.setBackgroundColor(currentStatus.opaqueColor());
                statusBar.setVisibility(View.VISIBLE);
            } else {
                statusBar.setVisibility(View.GONE);
            }
        }
        if (statusDot != null) {
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(hasActiveStatus
                ? currentStatus.opaqueColor()
                : ThemeHelper.resolveColor(context, R.attr.metaIconMuted, Color.GRAY));
            statusDot.setBackground(dot);
        }
        if (statusLabel != null) {
            statusLabel.setText(hasActiveStatus
                ? currentStatus.name
                : context.getString(R.string.meta_gallery_no_status));
        }
    }

    private void bindDownloadTileState(@NonNull View root) {
        int accent = ThemeHelper.resolveColor(context, androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        int iconColor = ThemeHelper.resolveColor(context, R.attr.metaIcon, context.getColor(R.color.meta_icon));
        int textSec = ThemeHelper.resolveColor(context, R.attr.metaTextSecondary, context.getColor(R.color.meta_text_secondary));
        int border = ThemeHelper.resolveColor(context, R.attr.metaBorderStrong, context.getColor(R.color.meta_border));
        boolean dark = ThemeHelper.isDarkThemeActive(context);

        boolean savedCompleted = downloadState.phase == GalleryDownloadTileState.Phase.SAVED;
        boolean canGoOnline = gallery.isLocal() && gallery.isValid();
        View offlineBadge = root.findViewById(R.id.gallery_offline_badge);
        if (offlineBadge != null) {
            offlineBadge.setVisibility(savedCompleted ? View.VISIBLE : View.GONE);
            offlineBadge.setClickable(canGoOnline);
            offlineBadge.setOnClickListener(canGoOnline ? v -> context.openOnlineVersion() : null);
        }

        CircularProgressIndicator dlRing = root.findViewById(R.id.action_download_ring);
        ImageView dlIcon = root.findViewById(R.id.action_download_icon);
        TextView dlLabel = root.findViewById(R.id.action_download_label);

        int fullIconPx = ThemeHelper.dp(context, 18);
        int innerIconPx = ThemeHelper.dp(context, 11);

        switch (downloadState.phase) {
            case QUEUED:
                if (dlRing != null) {
                    dlRing.setIndicatorColor(accent);
                    dlRing.setTrackColor(ColorUtils.setAlphaComponent(accent, dark ? 56 : 36));
                    applyRingMode(dlRing, true);
                }
                if (dlIcon != null) {
                    dlIcon.setVisibility(View.GONE);
                }
                if (dlLabel != null) {
                    dlLabel.setText(R.string.meta_gallery_action_queued);
                    dlLabel.setTextColor(accent);
                }
                break;
            case DOWNLOADING:
                if (dlRing != null) {
                    dlRing.setIndicatorColor(accent);
                    dlRing.setTrackColor(ColorUtils.setAlphaComponent(accent, dark ? 56 : 36));
                    applyRingMode(dlRing, false);
                    dlRing.setMax(100);
                    dlRing.setProgressCompat(downloadState.progressPercent, FluentMotion.animatorsEnabled());
                }
                if (dlIcon != null) {
                    resizeIcon(dlIcon, innerIconPx);
                    dlIcon.setImageResource(R.drawable.ic_pause);
                    dlIcon.setColorFilter(accent);
                    dlIcon.setVisibility(View.VISIBLE);
                }
                if (dlLabel != null) {
                    dlLabel.setText(String.format(Locale.US, "%d%%", downloadState.progressPercent));
                    dlLabel.setTextColor(accent);
                }
                break;
            case PAUSED:
                if (dlRing != null) {
                    dlRing.setIndicatorColor(iconColor);
                    dlRing.setTrackColor(border);
                    applyRingMode(dlRing, false);
                    dlRing.setMax(100);
                    dlRing.setProgressCompat(downloadState.progressPercent, false);
                }
                if (dlIcon != null) {
                    resizeIcon(dlIcon, innerIconPx);
                    dlIcon.setImageResource(R.drawable.ic_play);
                    dlIcon.setColorFilter(iconColor);
                    dlIcon.setVisibility(View.VISIBLE);
                }
                if (dlLabel != null) {
                    dlLabel.setText(R.string.meta_gallery_action_paused);
                    dlLabel.setTextColor(textSec);
                }
                break;
            case SAVED:
                if (dlRing != null) {
                    dlRing.setVisibility(View.GONE);
                }
                if (dlIcon != null) {
                    resizeIcon(dlIcon, fullIconPx);
                    dlIcon.setImageResource(R.drawable.ic_check);
                    dlIcon.setColorFilter(accent);
                    dlIcon.setVisibility(View.VISIBLE);
                }
                if (dlLabel != null) {
                    dlLabel.setText(R.string.meta_gallery_action_saved);
                    dlLabel.setTextColor(accent);
                }
                break;
            case IDLE:
            default:
                if (dlRing != null) {
                    dlRing.setVisibility(View.GONE);
                }
                if (dlIcon != null) {
                    resizeIcon(dlIcon, fullIconPx);
                    dlIcon.setImageResource(R.drawable.ic_meta_download);
                    dlIcon.setColorFilter(iconColor);
                    dlIcon.setVisibility(View.VISIBLE);
                }
                if (dlLabel != null) {
                    dlLabel.setText(R.string.meta_gallery_action_download);
                    dlLabel.setTextColor(textSec);
                }
                break;
        }
    }

    private static void applyRingMode(@NonNull CircularProgressIndicator ring, boolean wantIndeterminate) {
        if (ring.isIndeterminate() != wantIndeterminate) {
            ring.setVisibility(View.INVISIBLE);
            ring.setIndeterminate(wantIndeterminate);
        }
        ring.setVisibility(View.VISIBLE);
    }

    private static void resizeIcon(@NonNull ImageView icon, int sizePx) {
        ViewGroup.LayoutParams lp = icon.getLayoutParams();
        if (lp != null && (lp.width != sizePx || lp.height != sizePx)) {
            lp.width = sizePx;
            lp.height = sizePx;
            icon.setLayoutParams(lp);
        }
    }

    private void bindTagsSection(@NonNull View root) {
        View section = root.findViewById(R.id.gallery_tags_section);
        LinearLayout tagMaster = root.findViewById(R.id.tag_master);
        if (section == null || tagMaster == null) return;
        if (!gallery.hasGalleryData()) {
            section.setVisibility(View.GONE);
            return;
        }
        section.setVisibility(View.VISIBLE);
        if (tagMaster.getChildCount() > 0) return;

        TagList tagList = gallery.getGalleryData().getTags();
        int border = ThemeHelper.resolveColor(context, R.attr.metaBorder, context.getColor(R.color.meta_border));
        int mutedText = ThemeHelper.resolveColor(context, R.attr.metaTextMuted, context.getColor(R.color.meta_text_muted));
        boolean addedRow = false;

        for (TagType type : TagType.values) {
            int count = tagList.getCount(type);
            if (count <= 0) continue;

            if (addedRow) {
                View divider = new View(context);
                LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, ThemeHelper.dp(context, 1)));
                divLp.topMargin = ThemeHelper.dp(context, 8);
                divLp.bottomMargin = ThemeHelper.dp(context, 8);
                divider.setLayoutParams(divLp);
                divider.setBackgroundColor(border);
                tagMaster.addView(divider);
            }
            addedRow = true;

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView catLabel = new TextView(context);
            LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                ThemeHelper.dp(context, 72), LinearLayout.LayoutParams.WRAP_CONTENT);
            lblLp.topMargin = ThemeHelper.dp(context, 5);
            lblLp.setMarginEnd(ThemeHelper.dp(context, 8));
            catLabel.setLayoutParams(lblLp);
            catLabel.setText(context.getString(TAG_NAMES[type.getId()]).replace(":", "").trim().toUpperCase(Locale.US));
            catLabel.setTextColor(mutedText);
            catLabel.setTextSize(10.5f);
            catLabel.setTypeface(null, Typeface.BOLD);
            row.addView(catLabel);

            ChipGroup cg = new ChipGroup(context);
            cg.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            cg.setChipSpacingHorizontal(ThemeHelper.dp(context, 6));
            cg.setChipSpacingVertical(ThemeHelper.dp(context, 6));

            for (int i = 0; i < count; i++) {
                final Tag tag = tagList.getTag(type, i);
                cg.addView(createFluentTagPill(tag));
            }
            row.addView(cg);
            tagMaster.addView(row);
        }

        if (!addedRow) {
            section.setVisibility(View.GONE);
        }
    }

    @NonNull
    private View createFluentTagPill(@NonNull final Tag tag) {
        GalleryTagClassifier.TagVisualTone tone = GalleryTagClassifier.classify(tag);
        boolean dark = ThemeHelper.isDarkThemeActive(context);

        int sunken = ThemeHelper.resolveColor(context, R.attr.metaSunken, context.getColor(R.color.meta_sunken));
        int border = ThemeHelper.resolveColor(context, R.attr.metaBorder, context.getColor(R.color.meta_border));
        int textPrimary = ThemeHelper.resolveColor(context, R.attr.metaTextPrimary, context.getColor(R.color.meta_text_primary));
        int textMuted = ThemeHelper.resolveColor(context, R.attr.metaTextMuted, context.getColor(R.color.meta_text_muted));
        int accent = ThemeHelper.resolveColor(context, androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        int danger = ThemeHelper.resolveColor(context, R.attr.metaDanger, context.getColor(R.color.meta_danger));
        int warningColor = dark ? 0xFFF2A65A : 0xFFB85C14;

        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setClickable(true);
        pill.setFocusable(true);
        int padH = ThemeHelper.dp(context, 8.5f);
        int padV = ThemeHelper.dp(context, 4.5f);
        pill.setPadding(padH, padV, padH, padV);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(ThemeHelper.dp(context, 8));
        int strokePx = Math.max(1, ThemeHelper.dp(context, 1));

        int nameColor;
        switch (tone) {
            case FORMAT:
                bg.setColor(ColorUtils.setAlphaComponent(accent, dark ? 40 : 26));
                bg.setStroke(strokePx, ColorUtils.setAlphaComponent(accent, dark ? 115 : 88));
                nameColor = accent;
                break;
            case WARNING:
                bg.setColor(ColorUtils.setAlphaComponent(warningColor, dark ? 38 : 24));
                bg.setStroke(strokePx, ColorUtils.setAlphaComponent(warningColor, dark ? 120 : 95));
                nameColor = warningColor;
                break;
            case AVOIDED:
                bg.setColor(ColorUtils.setAlphaComponent(danger, dark ? 40 : 26));
                bg.setStroke(strokePx, ColorUtils.setAlphaComponent(danger, dark ? 125 : 95));
                nameColor = danger;
                break;
            case NEUTRAL:
            default:
                bg.setColor(sunken);
                bg.setStroke(strokePx, border);
                nameColor = textPrimary;
                break;
        }
        pill.setBackground(bg);

        TextView nameTv = new TextView(context);
        nameTv.setText(tag.getName());
        nameTv.setTextColor(nameColor);
        nameTv.setTextSize(11.5f);
        if (tone == GalleryTagClassifier.TagVisualTone.FORMAT || tone == GalleryTagClassifier.TagVisualTone.WARNING) {
            nameTv.setTypeface(null, Typeface.BOLD);
        }
        if (tone == GalleryTagClassifier.TagVisualTone.AVOIDED) {
            nameTv.setPaintFlags(nameTv.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        }
        pill.addView(nameTv);

        if (tag.getCount() > 0) {
            TextView countTv = new TextView(context);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cLp.setMarginStart(ThemeHelper.dp(context, 5));
            countTv.setLayoutParams(cLp);
            countTv.setText(GalleryTagClassifier.formatCompactCount(tag.getCount()));
            countTv.setTextColor(textMuted);
            countTv.setTextSize(10f);
            pill.addView(countTv);
        }

        FluentMotion.attachPressScale(pill, 0.95f);
        pill.setOnClickListener(v -> {
            Intent intent = new Intent(context, MainActivity.class);
            intent.putExtra(context.getPackageName() + ".TAG", tag);
            intent.putExtra(context.getPackageName() + ".ISBYTAG", true);
            context.startActivity(intent);
            FluentMotion.applyChildOpenTransition(context);
        });
        pill.setOnLongClickListener(v -> {
            CopyToClipboardActivity.copyTextToClipboard(context, tag.getName());
            Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show();
            return true;
        });
        return pill;
    }

    private void bindPagesHeaderAndColSwitcher(@NonNull View root) {
        TextView pagesTitle = root.findViewById(R.id.gallery_pages_title);
        if (pagesTitle != null) {
            pagesTitle.setText(context.getString(R.string.meta_gallery_pages_heading, gallery.getPageCount()));
        }

        int[] ids = new int[]{R.id.col_opt_1, R.id.col_opt_2, R.id.col_opt_3, R.id.col_opt_4};
        int surfaceElev = ThemeHelper.resolveColor(context, R.attr.metaSurfaceElevated, context.getColor(R.color.meta_surface_elevated));
        int accent = ThemeHelper.resolveColor(context, androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
        int muted = ThemeHelper.resolveColor(context, R.attr.metaTextMuted, context.getColor(R.color.meta_text_muted));
        float radius = ThemeHelper.dp(context, 6);

        for (int i = 0; i < ids.length; i++) {
            final int cols = i + 1;
            TextView opt = root.findViewById(ids[i]);
            if (opt == null) continue;
            boolean active = cols == colCount;
            if (active) {
                GradientDrawable pill = new GradientDrawable();
                pill.setCornerRadius(radius);
                pill.setColor(surfaceElev);
                opt.setBackground(pill);
                opt.setTextColor(accent);
            } else {
                opt.setBackground(null);
                opt.setTextColor(muted);
            }
            opt.setOnClickListener(v -> context.setColumnCount(cols));
        }
    }


    private void loadRelatedLayout(@NonNull ViewHolder holder) {
        final RecyclerView recyclerView = holder.master.findViewById(R.id.recycler);
        boolean hasOnlineList = false;
        List<SimpleGallery> onlineRelated = null;
        if (!gallery.isLocal() && gallery instanceof Gallery) {
            Gallery online = (Gallery) this.gallery;
            if (online.isRelatedLoaded() && !online.getRelated().isEmpty()) {
                hasOnlineList = true;
                onlineRelated = online.getRelated();
            }
        }
        boolean showLocalOnlineEntry = gallery.isLocal()
            && gallery.isValid()
            && gallery.getId() > 0
            && NetworkUtil.isOnline(context);
        if (!hasOnlineList && !showLocalOnlineEntry) {
            holder.master.setVisibility(View.GONE);
            return;
        }
        holder.master.setVisibility(View.VISIBLE);

        View moreBtn = holder.master.findViewById(R.id.btn_more_gallery);
        TextView moreLabel = holder.master.findViewById(R.id.btn_more_gallery_label);
        ImageView moreIcon = holder.master.findViewById(R.id.btn_more_gallery_icon);
        if (moreBtn != null) {
            int accent = ThemeHelper.resolveColor(context, androidx.appcompat.R.attr.colorPrimary, context.getColor(R.color.colorPrimary));
            boolean dark = ThemeHelper.isDarkThemeActive(context);
            GradientDrawable pill = new GradientDrawable();
            pill.setShape(GradientDrawable.RECTANGLE);
            pill.setCornerRadius(ThemeHelper.dp(context, 99));
            pill.setColor(ColorUtils.setAlphaComponent(accent, dark ? 42 : 28));
            pill.setStroke(Math.max(1, ThemeHelper.dp(context, 1)), ColorUtils.setAlphaComponent(accent, dark ? 130 : 100));
            moreBtn.setBackground(pill);
            if (moreLabel != null) moreLabel.setTextColor(accent);
            if (moreIcon != null) moreIcon.setColorFilter(accent);
            FluentMotion.attachPressScale(moreBtn, 0.95f);
            moreBtn.setOnClickListener(v -> context.openRelatedGalleries());
        }

        if (hasOnlineList && onlineRelated != null) {
            recyclerView.setVisibility(View.VISIBLE);
            if (recyclerView.getLayoutManager() == null) {
                recyclerView.setLayoutManager(new CustomGridLayoutManager(context, 1, RecyclerView.HORIZONTAL, false));
            }
            ListAdapter relatedAdapter = new ListAdapter(context);
            relatedAdapter.addGalleries(new ArrayList<>(onlineRelated));
            recyclerView.setAdapter(relatedAdapter);
        } else {
            recyclerView.setVisibility(View.GONE);
        }
    }


    private void loadPageLayout(@NonNull ViewHolder holder) {
        final int pos = holder.getBindingAdapterPosition();
        final ImageView imgView = holder.master.findViewById(R.id.image);
        GalleryCardBinder.resetCardState(holder.itemView, imgView);

        imgView.setOnClickListener(v -> context.startReaderAtPage(holder.getBindingAdapterPosition()));
        imgView.setOnLongClickListener(null);
        holder.master.setOnClickListener(v -> context.startReaderAtPage(holder.getBindingAdapterPosition()));
        holder.master.setOnLongClickListener(null);

        holder.pageNumber.setText(String.format(Locale.US, "%d", pos));

        if (policy == Policy.FULL) {
            PhotoView photoView = (PhotoView) imgView;
            photoView.setZoomable(Global.isZoomOneColumn());
            photoView.setOnMatrixChangeListener(rect -> photoView.setAllowParentInterceptOnEdge(photoView.getScale() <= 1f));
            photoView.setOnClickListener(v -> {
                if (photoView.getScale() <= 1f)
                    context.startReaderAtPage(holder.getBindingAdapterPosition());
            });
            View.OnLongClickListener listener = v -> {
                optionDialog(imgView, pos);
                return true;
            };
            imgView.setOnLongClickListener(listener);
            holder.master.setOnLongClickListener(listener);
        } else {
            FluentMotion.attachPressScale(holder.itemView, 0.97f);
        }

        loadImageOnPolicy(imgView, pos);
    }

    private void optionDialog(ImageView imgView, final int pos) {
        ArrayAdapter<String> options = new ArrayAdapter<>(context, android.R.layout.select_dialog_item);
        options.add(context.getString(R.string.share));
        options.add(context.getString(R.string.rotate_image));
        options.add(context.getString(R.string.bookmark_here));
        if (Global.hasStoragePermission(context))
            options.add(context.getString(R.string.save_page));
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context);
        builder.setTitle(R.string.settings).setIcon(R.drawable.ic_share);
        builder.setAdapter(options, (dialog, which) -> {
            switch (which) {
                case 0:
                    openSendImageDialog(imgView, pos);
                    break;
                case 1:
                    rotate(pos);
                    break;
                case 2:
                    new Thread(() -> {
                        Queries.ResumeTable.insert(gallery.getId(), pos);
                        context.runOnUiThread(() -> updateResumePage(pos));
                    }).start();
                    break;
                case 3:
                    String baseName = String.format(Locale.US, "%d-%d", gallery.getId(), pos);
                    File localFile = directory == null ? null : directory.getPage(pos);
                    android.net.Uri pageUrl = (!gallery.isLocal() && gallery instanceof Gallery)
                        ? ((Gallery) gallery).getPageUrl(pos - 1)
                        : null;
                    PageImageSaver.savePageAsync(
                        context,
                        Global.SCREENFOLDER,
                        baseName,
                        localFile,
                        pageUrl,
                        imgView.getDrawable(),
                        (success, label, safFallbackUsed) -> {
                            String msg;
                            if (!success) {
                                msg = context.getString(R.string.failed);
                            } else if (safFallbackUsed && label != null) {
                                msg = context.getString(R.string.meta_saved_image_saf_fallback, label);
                            } else if (label != null) {
                                msg = context.getString(R.string.meta_saved_image_toast, label);
                            } else {
                                msg = context.getString(R.string.export_finished);
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show();
                        }
                    );
                    break;
            }
        }).show();
    }

    private void openSendImageDialog(ImageView img, int pos) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context);
        builder.setPositiveButton(R.string.yes, (dialog, which) -> sendImage(img, pos, true))
            .setNegativeButton(R.string.no, (dialog, which) -> sendImage(img, pos, false))
            .setCancelable(true).setTitle(R.string.send_with_title)
            .setMessage(R.string.caption_send_with_title)
            .show();
    }

    private void sendImage(ImageView img, int pos, boolean text) {
        Utility.sendImage(context, img.getDrawable(), text ? gallery.sharePageUrl(pos - 1) : null);
    }

    private void rotate(int pos) {
        angles.append(pos, (angles.get(pos) + 270) % 360);
        context.runOnUiThread(() -> notifyItemChanged(pos));
    }

    private void loadImageOnPolicy(ImageView imgView, int pos) {
        final File file = directory == null ? null : directory.getPage(pos);
        int angle = angles.get(pos);

        if (policy == Policy.FULL) {
            if (file != null && file.exists())
                ImageDownloadUtility.loadImageOp(context, imgView, file, angle);
            else if (!gallery.isLocal()) {
                Gallery ent = (Gallery) gallery;
                ImageDownloadUtility.loadImageOp(context, imgView, ent, pos - 1, angle);
            } else ImageDownloadUtility.loadImage(R.mipmap.ic_launcher, imgView);
        } else {
            if (file != null && file.exists())
                ImageDownloadUtility.loadImage(context, file, imgView);
            else if (!gallery.isLocal()) {
                Gallery ent = (Gallery) gallery;
                ImageDownloadUtility.downloadPage(context, imgView, ent, pos - 1, false);
            } else ImageDownloadUtility.loadImage(R.mipmap.ic_launcher, imgView);
        }
    }

    @Override
    public int getItemViewType(int position) {
        return positionToType(position).ordinal();
    }

    @Override
    public int getItemCount() {
        return gallery.getPageCount() + 2;
    }

    public enum Type {TAG, PAGE, RELATED}

    public enum Policy {PROPORTION, FULL}

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final View master;
        final TextView pageNumber;

        ViewHolder(View v, Type type) {
            super(v);
            master = v.findViewById(R.id.master);
            pageNumber = v.findViewById(R.id.page_number);
            if (Global.useRtl()) v.setRotationY(180);
        }
    }
}
