package com.kana.meta.data.archive

enum class LocalContainerFormat(val badgeLabel: String?) {
    FOLDER(null),
    CBZ("CBZ"),
    ZIP("ZIP"),
    PDF("PDF");

    val isArchiveFile: Boolean
        get() = this != FOLDER
}

enum class GalleryDownloadFormat(val storageKey: Int, val displayLabel: String, val extension: String?) {
    FOLDER(0, "Folder (NClientV3 Compatible)", null),
    CBZ(1, "CBZ Archive (.cbz)", "cbz"),
    ZIP(2, "ZIP Archive (.zip)", "zip");

    companion object {
        fun fromStorageKey(key: Int): GalleryDownloadFormat =
            entries.firstOrNull { it.storageKey == key } ?: FOLDER
    }
}

enum class GalleryExportFormat(
    val code: String,
    val displayLabel: String,
    val extension: String,
    val mimeType: String
) {
    CBZ("cbz", "CBZ Comic Archive", "cbz", "application/vnd.comicbook+zip"),
    ZIP("zip", "ZIP Archive", "zip", "application/zip"),
    PDF("pdf", "PDF Document", "pdf", "application/pdf");

    companion object {
        fun fromCode(code: String?): GalleryExportFormat =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: ZIP
    }
}
