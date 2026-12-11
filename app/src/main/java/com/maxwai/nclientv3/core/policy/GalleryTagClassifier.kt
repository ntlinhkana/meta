package com.maxwai.nclientv3.core.policy

import com.maxwai.nclientv3.core.model.Tag
import com.maxwai.nclientv3.core.model.TagList
import com.maxwai.nclientv3.core.model.TagStatus
import java.util.Locale

object GalleryTagClassifier {
    const val FALLBACK_CREATOR: String = "Jane Doe"

    enum class TagVisualTone {
        NEUTRAL,
        FORMAT,
        WARNING,
        AVOIDED
    }

    private val FORMAT_TAGS: Set<String> = hashSetOf(
        "full color",
        "webtoon",
        "animated",
        "uncensored"
    )

    private val WARNING_TAGS: Set<String> = hashSetOf(
        "guro",
        "scat",
        "insect",
        "snuff",
        "ryona",
        "cannibalism",
        "gore",
        "amputee",
        "necrophilia",
        "bestiality"
    )

    fun classify(rawTagName: String?, status: TagStatus?): TagVisualTone {
        if (status == TagStatus.AVOIDED) return TagVisualTone.AVOIDED
        val normalized = rawTagName?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalized.isEmpty()) return TagVisualTone.NEUTRAL
        if (normalized in WARNING_TAGS) return TagVisualTone.WARNING
        if (normalized in FORMAT_TAGS) return TagVisualTone.FORMAT
        return TagVisualTone.NEUTRAL
    }

    fun classify(tag: Tag?): TagVisualTone = if (tag == null) TagVisualTone.NEUTRAL else classify(tag.name, tag.status)

    fun resolveCreator(tags: TagList?): String = tags?.primaryArtistOrGroup() ?: FALLBACK_CREATOR

    fun resolveArtistOrGroup(tags: TagList?): String? = tags?.primaryArtistOrGroup()
}
