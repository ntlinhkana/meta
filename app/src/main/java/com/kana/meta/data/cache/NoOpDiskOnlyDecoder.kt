package com.kana.meta.data.cache

import coil3.ColorImage
import coil3.Extras
import coil3.ImageLoader
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.getExtra
import coil3.request.Options

val DISK_ONLY_PRELOAD_EXTRA: Extras.Key<Boolean> = Extras.Key(default = false)

class NoOpDiskOnlyDecoder(
    private val source: ImageSource
) : Decoder {

    override suspend fun decode(): DecodeResult {
        try {
            source.close()
        } catch (_: Throwable) {
        }
        return DecodeResult(
            image = ColorImage(
                color = 0,
                width = 1,
                height = 1,
                size = 0L,
                shareable = true
            ),
            isSampled = false
        )
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceFetchResult,
            options: Options,
            imageLoader: ImageLoader
        ): Decoder? {
            if (!options.getExtra(DISK_ONLY_PRELOAD_EXTRA)) return null
            return NoOpDiskOnlyDecoder(result.source)
        }
    }
}
