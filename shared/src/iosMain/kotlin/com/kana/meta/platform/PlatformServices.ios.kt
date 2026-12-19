package com.kana.meta.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.PlatformContext
import com.kana.meta.MetaIosRuntimeBridge
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.ui.screens.reader.TallStripTilingPolicy
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.suspendCancellableCoroutine
import okio.Path
import okio.Path.Companion.toPath
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFNumberSInt32Type
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageCreateWithImageInRect
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGPDFContextBeginPage
import platform.CoreGraphics.CGPDFContextClose
import platform.CoreGraphics.CGPDFContextCreateWithURL
import platform.CoreGraphics.CGPDFContextEndPage
import platform.CoreGraphics.CGRect
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.CoreGraphics.kCGPDFContextMediaBox
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateImageAtIndex
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.CGImageSourceCreateWithURL
import platform.ImageIO.CGImageSourceGetCount
import platform.ImageIO.CGImageSourceRef
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import platform.ImageIO.kCGImagePropertyOrientation
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceShouldCache
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import platform.Photos.PHAccessLevelAddOnly
import platform.Photos.PHAssetCreationRequest
import platform.Photos.PHAssetResourceTypePhoto
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHAuthorizationStatusLimited
import platform.Photos.PHPhotoLibrary
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskInvalid
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIImage
import platform.UIKit.UIPasteboard
import platform.UIKit.UIPresentationController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.UIKit.presentationController
import platform.UniformTypeIdentifiers.UTTypeZIP
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume

actual object PlatformCoilSupport {
    actual fun platformContext(): PlatformContext = PlatformContext.INSTANCE

    actual fun recommendedMemoryCacheBytes(): Long {
        val physicalBytes = NSProcessInfo.processInfo.physicalMemory.toLong()
        return PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(physicalBytes)
    }

    actual fun recommendedDecoderParallelism(): Int {
        val physicalBytes = NSProcessInfo.processInfo.physicalMemory.toLong()
        return PlatformCoilMemoryPolicy.recommendedDecoderParallelism(physicalBytes)
    }

    actual fun recommendedTier1PreloadAhead(): Int {
        val physicalBytes = NSProcessInfo.processInfo.physicalMemory.toLong()
        return PlatformCoilMemoryPolicy.recommendedTier1PreloadAhead(physicalBytes)
    }
}

actual object PlatformNotifications {
    private val stateLock = PlatformLock()
    private var disguiseActiveOverride: Boolean? = null

    actual fun setDisguiseModeActive(enabled: Boolean) {
        stateLock.withLock {
            disguiseActiveOverride = enabled
        }
    }

    private fun isDisguiseActive(): Boolean {
        stateLock.withLock {
            disguiseActiveOverride?.let { return it }
        }
        return PlatformStartupTheme.isPersistedDisguiseActive()
    }

    private fun isBundledIosApp(): Boolean {
        val bundle = NSBundle.mainBundle
        val bundleId = bundle.bundleIdentifier?.trim()
        val bundlePath = bundle.bundlePath
        return !bundleId.isNullOrEmpty() && bundlePath.endsWith(".app")
    }

    actual fun ensurePermissionAndChannels() {
        if (!isBundledIosApp()) return
        val center = UNUserNotificationCenter.currentNotificationCenter()
        center.requestAuthorizationWithOptions(
            UNAuthorizationOptionAlert or UNAuthorizationOptionSound
        ) { _, _ -> }
    }

    actual fun post(id: String, title: String, body: String) {
        if (!isBundledIosApp()) return
        val (safeTitle, safeBody) = com.kana.meta.core.policy.DisguisePrivacyPolicy.maskNotification(
            disguiseActive = isDisguiseActive(),
            title = title,
            body = body
        )
        val content = UNMutableNotificationContent().apply {
            setTitle(safeTitle)
            setBody(safeBody)
        }
        val req = UNNotificationRequest.requestWithIdentifier(
            identifier = id,
            content = content,
            trigger = null
        )
        UNUserNotificationCenter.currentNotificationCenter().addNotificationRequest(req, withCompletionHandler = null)
    }

    actual fun cancel(id: String) {
        if (!isBundledIosApp()) return
        val center = UNUserNotificationCenter.currentNotificationCenter()
        center.removePendingNotificationRequestsWithIdentifiers(listOf(id))
        center.removeDeliveredNotificationsWithIdentifiers(listOf(id))
    }
}

actual object PlatformBackgroundTask {
    private data class BgTaskEntry(
        var iosTaskId: ULong = UIBackgroundTaskInvalid,
        var ended: Boolean = false
    )

    private val lock = PlatformLock()
    private var nextToken: Long = 1L
    private val activeTasks = HashMap<Long, BgTaskEntry>()

    actual fun begin(name: String, onExpire: (() -> Unit)?): Long {
        val bundle = NSBundle.mainBundle
        val isBundled = !bundle.bundleIdentifier.isNullOrBlank() && bundle.bundlePath.endsWith(".app")
        if (!isBundled) {
            return 0L
        }
        val token = lock.withLock {
            val assigned = nextToken
            nextToken += 1L
            activeTasks[assigned] = BgTaskEntry()
            assigned
        }
        dispatch_async(dispatch_get_main_queue()) {
            val alreadyEnded = lock.withLock {
                val entry = activeTasks[token]
                if (entry == null || entry.ended) {
                    activeTasks.remove(token)
                    true
                } else {
                    false
                }
            }
            if (alreadyEnded) return@dispatch_async

            val app = UIApplication.sharedApplication
            var startedId = UIBackgroundTaskInvalid
            startedId = app.beginBackgroundTaskWithName(name) {
                runCatching { onExpire?.invoke() }
                val idToEnd = lock.withLock {
                    val entry = activeTasks.remove(token)
                    val captured = entry?.iosTaskId ?: startedId
                    if (entry != null) entry.ended = true
                    captured
                }
                if (idToEnd != UIBackgroundTaskInvalid) {
                    app.endBackgroundTask(idToEnd)
                }
            }
            val endImmediately = lock.withLock {
                val entry = activeTasks[token]
                if (entry == null || entry.ended) {
                    activeTasks.remove(token)
                    true
                } else {
                    entry.iosTaskId = startedId
                    false
                }
            }
            if (endImmediately && startedId != UIBackgroundTaskInvalid) {
                app.endBackgroundTask(startedId)
            }
        }
        return token
    }

    actual fun end(token: Long) {
        if (token <= 0L) return
        val iosIdToEnd = lock.withLock {
            val entry = activeTasks[token] ?: return@withLock UIBackgroundTaskInvalid
            entry.ended = true
            val currentIosId = entry.iosTaskId
            if (currentIosId != UIBackgroundTaskInvalid) {
                activeTasks.remove(token)
            }
            currentIosId
        }
        if (iosIdToEnd != UIBackgroundTaskInvalid) {
            dispatch_async(dispatch_get_main_queue()) {
                UIApplication.sharedApplication.endBackgroundTask(iosIdToEnd)
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
actual object PlatformPdfExporter {
    private const val MAX_PDF_DIM_PX: Int = 2400

    actual fun exportImagesToPdf(imagePaths: List<Path>, outputPdfPath: Path): Boolean {
        return exportPagesToPdf(imagePaths.map { it.toString() }, outputPdfPath)
    }

    actual fun exportPagesToPdf(pageRefs: List<String>, outputPdfPath: Path): Boolean {
        if (pageRefs.isEmpty()) return false
        val fm = NSFileManager.defaultManager
        outputPdfPath.parent?.let { parent ->
            fm.createDirectoryAtPath(
                parent.toString(),
                withIntermediateDirectories = true,
                attributes = null,
                error = null
            )
        }
        val finalStr = outputPdfPath.toString()
        val tmpStr = "$finalStr.${PlatformTime.currentTimeMillis()}.tmp"
        if (fm.fileExistsAtPath(tmpStr)) {
            fm.removeItemAtPath(tmpStr, error = null)
        }
        val tmpUrl = NSURL.fileURLWithPath(tmpStr)
        val cfOutUrl = CFBridgingRetain(tmpUrl) ?: return false
        val pdfCtx = try {
            CGPDFContextCreateWithURL(cfOutUrl as platform.CoreFoundation.CFURLRef, null, null)
        } finally {
            platform.CoreFoundation.CFRelease(cfOutUrl)
        } ?: return false

        var writtenPages = 0
        var closed = false
        try {
            for (ref in pageRefs) {
                autoreleasepool {
                    val imgSource = openImageSource(ref) ?: return@autoreleasepool
                    try {
                        val cgImg = decodeBoundedCgImage(imgSource, MAX_PDF_DIM_PX) ?: return@autoreleasepool
                        try {
                            val w = CGImageGetWidth(cgImg).toDouble()
                            val h = CGImageGetHeight(cgImg).toDouble()
                            if (w <= 0.0 || h <= 0.0) return@autoreleasepool
                            memScoped {
                                val box = alloc<CGRect>()
                                box.origin.x = 0.0
                                box.origin.y = 0.0
                                box.size.width = w
                                box.size.height = h
                                val boxData = NSData.create(
                                    bytes = box.ptr,
                                    length = sizeOf<CGRect>().toULong()
                                )
                                val cfBoxData = CFBridgingRetain(boxData)
                                val pageInfo = CFDictionaryCreateMutable(
                                    null,
                                    1,
                                    kCFTypeDictionaryKeyCallBacks.ptr,
                                    kCFTypeDictionaryValueCallBacks.ptr
                                )
                                if (cfBoxData != null && pageInfo != null) {
                                    try {
                                        CFDictionaryAddValue(pageInfo, kCGPDFContextMediaBox, cfBoxData)
                                        CGPDFContextBeginPage(pdfCtx, pageInfo as CFDictionaryRef)
                                        CGContextDrawImage(pdfCtx, CGRectMake(0.0, 0.0, w, h), cgImg)
                                        CGPDFContextEndPage(pdfCtx)
                                        writtenPages++
                                    } finally {
                                        CFRelease(pageInfo)
                                        CFRelease(cfBoxData)
                                    }
                                } else {
                                    if (pageInfo != null) CFRelease(pageInfo)
                                    if (cfBoxData != null) CFRelease(cfBoxData)
                                }
                            }
                        } finally {
                            CGImageRelease(cgImg)
                        }
                    } finally {
                        CFRelease(imgSource)
                    }
                }
            }
            CGPDFContextClose(pdfCtx)
            closed = true
        } finally {
            if (!closed) {
                runCatching { CGPDFContextClose(pdfCtx) }
            }
            CGContextRelease(pdfCtx)
        }

        if (writtenPages <= 0 || !fm.fileExistsAtPath(tmpStr)) {
            if (fm.fileExistsAtPath(tmpStr)) fm.removeItemAtPath(tmpStr, error = null)
            return false
        }
        ArchiveDocumentEngine.closeSessionsSync(finalStr)
        if (fm.fileExistsAtPath(finalStr)) {
            fm.removeItemAtPath(finalStr, error = null)
        }
        val moved = fm.moveItemAtPath(tmpStr, toPath = finalStr, error = null)
        if (!moved) {
            if (fm.fileExistsAtPath(tmpStr)) fm.removeItemAtPath(tmpStr, error = null)
            return false
        }
        return fm.fileExistsAtPath(finalStr)
    }

    private fun openImageSource(ref: String): platform.ImageIO.CGImageSourceRef? {
        return if (ArchivePageUri.isArchiveUri(ref)) {
            val bytes = ArchiveDocumentEngine.readArchivePageBytes(ref) ?: return null
            if (bytes.size < 8) return null
            val nsData = bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
            val cfData = CFBridgingRetain(nsData) ?: return null
            try {
                CGImageSourceCreateWithData(cfData as platform.CoreFoundation.CFDataRef, null)
            } finally {
                CFRelease(cfData)
            }
        } else {
            val nsUrl = NSURL.fileURLWithPath(ref)
            val cfUrl = CFBridgingRetain(nsUrl) ?: return null
            try {
                CGImageSourceCreateWithURL(cfUrl as platform.CoreFoundation.CFURLRef, null)
            } finally {
                CFRelease(cfUrl)
            }
        }
    }

    private fun decodeBoundedCgImage(
        source: platform.ImageIO.CGImageSourceRef,
        maxEdgePx: Int
    ): platform.CoreGraphics.CGImageRef? {
        val opts = CFDictionaryCreateMutable(
            null,
            4,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr
        ) ?: return null
        val cfMaxPx = CFBridgingRetain(NSNumber(int = maxEdgePx.coerceIn(64, 4096))) ?: run {
            CFRelease(opts)
            return null
        }
        return try {
            CFDictionaryAddValue(opts, kCGImageSourceShouldCache, kCFBooleanFalse)
            CFDictionaryAddValue(opts, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
            CFDictionaryAddValue(opts, kCGImageSourceCreateThumbnailWithTransform, kCFBooleanTrue)
            CFDictionaryAddValue(opts, kCGImageSourceThumbnailMaxPixelSize, cfMaxPx)
            CGImageSourceCreateThumbnailAtIndex(source, 0uL, opts as CFDictionaryRef)
        } finally {
            CFRelease(opts)
            CFRelease(cfMaxPx)
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
actual object PlatformPhotosAndShare {
    private var activePickerDelegate: NSObject? = null
    private var activeActivityDismissDelegate: NSObject? = null

    private fun makeOneShotModalRelease(): () -> Unit {
        val releaseLock = PlatformLock()
        var released = false
        return {
            val shouldEnd = releaseLock.withLock {
                if (released) {
                    false
                } else {
                    released = true
                    true
                }
            }
            if (shouldEnd) {
                MetaIosRuntimeBridge.endSystemModalOrAuth()
            }
        }
    }

    actual suspend fun saveImageToPhotos(bytes: ByteArray, fileName: String): Pair<Boolean, String> {
        return suspendCancellableCoroutine { cont ->
            PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelAddOnly) { status ->
                val allowed = status == PHAuthorizationStatusAuthorized || status == PHAuthorizationStatusLimited
                if (!allowed) {
                    if (cont.isActive) cont.resume(false to "Photos permission denied")
                    return@requestAuthorizationForAccessLevel
                }
                val nsData: NSData = if (bytes.isEmpty()) {
                    NSData()
                } else {
                    bytes.usePinned { pinned ->
                        NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
                    }
                }
                PHPhotoLibrary.sharedPhotoLibrary().performChanges({
                    val req = PHAssetCreationRequest.creationRequestForAsset()
                    req.addResourceWithType(PHAssetResourceTypePhoto, data = nsData, options = null)
                }) { success, error ->
                    if (cont.isActive) {
                        if (success) {
                            cont.resume(true to "Photos Library")
                        } else {
                            cont.resume(false to (error?.localizedDescription ?: "Failed saving to Photos"))
                        }
                    }
                }
            }
        }
    }

    actual fun shareFile(path: Path, title: String) {
        val url = NSURL.fileURLWithPath(path.toString())
        presentActivitySheet(listOf(url))
    }

    actual fun shareFiles(paths: List<Path>, title: String) {
        val urls = paths.mapNotNull { p ->
            val raw = p.toString().trim()
            if (raw.isEmpty()) null else NSURL.fileURLWithPath(raw)
        }
        if (urls.isNotEmpty()) {
            presentActivitySheet(urls)
        }
    }

    actual fun shareText(text: String) {
        presentActivitySheet(listOf(text))
    }

    actual fun openExternalUrl(url: String): Boolean {
        val nsUrl = NSURL.URLWithString(url) ?: return false
        dispatch_async(dispatch_get_main_queue()) {
            UIApplication.sharedApplication.openURL(nsUrl, options = emptyMap<Any?, Any?>(), completionHandler = null)
        }
        return true
    }

    actual fun openExternalUrlWithFallback(urls: List<String>): Boolean {
        val parsed = urls.mapNotNull { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) null else NSURL.URLWithString(trimmed)
        }
        if (parsed.isEmpty()) return false
        fun attempt(index: Int) {
            if (index >= parsed.size) return
            UIApplication.sharedApplication.openURL(
                parsed[index],
                options = emptyMap<Any?, Any?>()
            ) { success ->
                if (!success && index + 1 < parsed.size) {
                    dispatch_async(dispatch_get_main_queue()) {
                        attempt(index + 1)
                    }
                }
            }
        }
        dispatch_async(dispatch_get_main_queue()) {
            attempt(0)
        }
        return true
    }

    actual fun copyToClipboard(text: String) {
        dispatch_async(dispatch_get_main_queue()) {
            UIPasteboard.generalPasteboard.string = text
        }
    }

    actual suspend fun readClipboardText(maxChars: Int): String? = suspendCancellableCoroutine { cont ->
        fun readOnMain(): String? {
            return runCatching {
                val pb = UIPasteboard.generalPasteboard
                if (!pb.hasStrings) return@runCatching null
                val raw = pb.string ?: return@runCatching null
                val capped = if (maxChars > 0 && raw.length > maxChars) raw.substring(0, maxChars) else raw
                capped.takeIf { it.isNotBlank() }
            }.getOrNull()
        }
        if (NSThread.isMainThread) {
            cont.resume(readOnMain())
        } else {
            dispatch_async(dispatch_get_main_queue()) {
                if (cont.isActive) {
                    cont.resume(readOnMain())
                }
            }
        }
    }

    actual fun presentBackupExportPicker(sourcePath: Path, onFinished: (Boolean, String) -> Unit) {
        dispatch_async(dispatch_get_main_queue()) {
            val top = findTopViewController()
            if (top == null) {
                onFinished(false, "Unable to locate active screen")
                return@dispatch_async
            }
            val url = NSURL.fileURLWithPath(sourcePath.toString())
            val picker = UIDocumentPickerViewController(forExportingURLs = listOf(url), asCopy = true)
            configureIpadPopover(picker, top)
            MetaIosRuntimeBridge.beginSystemModalOrAuth()
            val releaseModal = makeOneShotModalRelease()
            val callbackLock = PlatformLock()
            var finished = false
            fun finishOnce(ok: Boolean, msg: String) {
                val fire = callbackLock.withLock {
                    if (finished) false else {
                        finished = true
                        true
                    }
                }
                if (fire) {
                    activePickerDelegate = null
                    releaseModal()
                    onFinished(ok, msg)
                }
            }
            val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol, UIAdaptivePresentationControllerDelegateProtocol {
                override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                    finishOnce(true, "Backup exported to Files")
                }

                override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                    finishOnce(false, "Export cancelled")
                }

                override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
                    finishOnce(false, "Export cancelled")
                }
            }
            activePickerDelegate = delegate
            picker.delegate = delegate
            picker.presentationController?.delegate = delegate
            top.presentViewController(picker, animated = true, completion = null)
        }
    }

    actual fun presentBackupImportPicker(onPickedPath: (Path?) -> Unit) {
        dispatch_async(dispatch_get_main_queue()) {
            val top = findTopViewController()
            if (top == null) {
                onPickedPath(null)
                return@dispatch_async
            }
            val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeZIP), asCopy = true)
            configureIpadPopover(picker, top)
            MetaIosRuntimeBridge.beginSystemModalOrAuth()
            val releaseModal = makeOneShotModalRelease()
            val callbackLock = PlatformLock()
            var finished = false
            fun finishOnce(path: Path?) {
                val fire = callbackLock.withLock {
                    if (finished) false else {
                        finished = true
                        true
                    }
                }
                if (fire) {
                    activePickerDelegate = null
                    releaseModal()
                    onPickedPath(path)
                }
            }
            val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol, UIAdaptivePresentationControllerDelegateProtocol {
                override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                    val pickedUrl = didPickDocumentsAtURLs.firstOrNull() as? NSURL
                    if (pickedUrl == null) {
                        finishOnce(null)
                        return
                    }
                    val accessed = pickedUrl.startAccessingSecurityScopedResource()
                    try {
                        val srcPath = pickedUrl.path
                        if (srcPath != null) {
                            val tmpCopy = "${NSTemporaryDirectory().trimEnd('/')}/meta_import_${PlatformTime.currentTimeMillis()}.zip"
                            val fm = NSFileManager.defaultManager
                            if (fm.fileExistsAtPath(tmpCopy)) {
                                fm.removeItemAtPath(tmpCopy, error = null)
                            }
                            val copied = fm.copyItemAtPath(srcPath, toPath = tmpCopy, error = null)
                            finishOnce(if (copied) tmpCopy.toPath() else srcPath.toPath())
                        } else {
                            finishOnce(null)
                        }
                    } finally {
                        if (accessed) pickedUrl.stopAccessingSecurityScopedResource()
                    }
                }

                override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                    finishOnce(null)
                }

                override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
                    finishOnce(null)
                }
            }
            activePickerDelegate = delegate
            picker.delegate = delegate
            picker.presentationController?.delegate = delegate
            top.presentViewController(picker, animated = true, completion = null)
        }
    }

    private fun presentActivitySheet(items: List<Any>) {
        dispatch_async(dispatch_get_main_queue()) {
            val top = findTopViewController() ?: return@dispatch_async
            val vc = UIActivityViewController(activityItems = items, applicationActivities = null)
            configureIpadPopover(vc, top)
            MetaIosRuntimeBridge.beginSystemModalOrAuth()
            val releaseModal = makeOneShotModalRelease()
            val dismissDelegate = object : NSObject(), UIAdaptivePresentationControllerDelegateProtocol {
                override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
                    activeActivityDismissDelegate = null
                    releaseModal()
                }
            }
            activeActivityDismissDelegate = dismissDelegate
            vc.presentationController?.delegate = dismissDelegate
            vc.completionWithItemsHandler = { _, _, _, _ ->
                activeActivityDismissDelegate = null
                releaseModal()
            }
            top.presentViewController(vc, animated = true, completion = null)
        }
    }

    private fun configureIpadPopover(vc: UIViewController, host: UIViewController) {
        vc.popoverPresentationController?.let { pop ->
            pop.sourceView = host.view
            pop.sourceRect = CGRectMake(
                host.view.bounds.useContents { size.width } / 2.0,
                host.view.bounds.useContents { size.height } / 2.0,
                1.0,
                1.0
            )
        }
    }

    private fun findTopViewController(): UIViewController? {
        val scenes = UIApplication.sharedApplication.connectedScenes
        var root: UIViewController? = null
        for (scene in scenes) {
            val ws = scene as? UIWindowScene ?: continue
            val keyWin = ws.windows.firstOrNull { (it as? UIWindow)?.isKeyWindow() == true } as? UIWindow
            if (keyWin?.rootViewController != null) {
                root = keyWin.rootViewController
                break
            }
        }
        var current = root
        while (current?.presentedViewController != null) {
            current = current.presentedViewController
        }
        return current
    }
}

@OptIn(ExperimentalForeignApi::class)
actual object PlatformTallStripDecoder {
    private const val MAX_POOLED_SOURCES: Int = 3
    private const val MAX_TILE_DIM_PX: Int = 2048
    private const val MAX_TILE_PIXELS_BYTES: Long = 32L * 1024L * 1024L

    private class PooledImageSource(
        val key: String,
        val lastModifiedMs: Long,
        val length: Long,
        val source: CGImageSourceRef,
        val width: Int,
        val height: Int,
        val orientation: Int,
        val isAnimated: Boolean
    ) {
        var activeLeases: Int = 0
        var evicted: Boolean = false
        var released: Boolean = false
    }

    private val poolLock = PlatformLock()
    private val sourcePool = LinkedHashMap<String, PooledImageSource>(MAX_POOLED_SOURCES + 2)

    actual fun clearPool() {
        val toRelease = ArrayList<PooledImageSource>(MAX_POOLED_SOURCES)
        poolLock.withLock {
            for (entry in sourcePool.values) {
                entry.evicted = true
                if (entry.activeLeases == 0 && !entry.released) {
                    entry.released = true
                    toRelease.add(entry)
                }
            }
            sourcePool.clear()
        }
        for (entry in toRelease) {
            runCatching { CFRelease(entry.source) }
        }
    }

    private fun acquireSource(path: Path): PooledImageSource? {
        val key = path.toString()
        val meta = runCatching { PlatformFs.fileSystem.metadataOrNull(path) }.getOrNull() ?: return null
        val len = meta.size ?: return null
        if (!meta.isRegularFile || len <= 0L) return null
        val mtimeMs = PlatformFs.lastModifiedMillis(path)

        var staleToRelease: PooledImageSource? = null
        poolLock.withLock {
            val existing = sourcePool.remove(key)
            if (existing != null) {
                if (existing.lastModifiedMs == mtimeMs && existing.length == len && !existing.evicted && !existing.released) {
                    existing.activeLeases++
                    sourcePool[key] = existing
                    return existing
                }
                existing.evicted = true
                if (existing.activeLeases == 0 && !existing.released) {
                    existing.released = true
                    staleToRelease = existing
                }
            }
        }
        staleToRelease?.let { runCatching { CFRelease(it.source) } }

        val src = autoreleasepool {
            val url = NSURL.fileURLWithPath(key)
            val cfUrl = CFBridgingRetain(url) ?: return@autoreleasepool null
            try {
                CGImageSourceCreateWithURL(cfUrl as platform.CoreFoundation.CFURLRef, null)
            } finally {
                CFRelease(cfUrl)
            }
        } ?: return null

        var transferredToPool = false
        try {
            val isAnim = CGImageSourceGetCount(src) > 1uL
            val props = CGImageSourceCopyPropertiesAtIndex(src, 0uL, null)
            val width: Int
            val height: Int
            val orientation: Int
            if (props != null) {
                try {
                    val rawW = readCfInt(props, kCGImagePropertyPixelWidth)
                    val rawH = readCfInt(props, kCGImagePropertyPixelHeight)
                    val orient = readCfInt(props, kCGImagePropertyOrientation).let { if (it in 1..8) it else 1 }
                    val swapAxes = orient in 5..8
                    width = if (swapAxes) rawH else rawW
                    height = if (swapAxes) rawW else rawH
                    orientation = orient
                } finally {
                    CFRelease(props)
                }
            } else {
                width = 0
                height = 0
                orientation = 1
            }
            if (width <= 0 || height <= 0) {
                return null
            }

            val created = PooledImageSource(
                key = key,
                lastModifiedMs = mtimeMs,
                length = len,
                source = src,
                width = width,
                height = height,
                orientation = orientation,
                isAnimated = isAnim
            )
            transferredToPool = true
            val evictedIdle = ArrayList<PooledImageSource>(2)
            var duplicateToRelease: PooledImageSource? = null
            val chosen: PooledImageSource = poolLock.withLock {
                val raced = sourcePool.remove(key)
                if (raced != null && raced.lastModifiedMs == mtimeMs && raced.length == len && !raced.evicted && !raced.released) {
                    raced.activeLeases++
                    sourcePool[key] = raced
                    duplicateToRelease = created
                    raced
                } else {
                    if (raced != null) {
                        raced.evicted = true
                        if (raced.activeLeases == 0 && !raced.released) {
                            raced.released = true
                            evictedIdle.add(raced)
                        }
                    }
                    created.activeLeases = 1
                    sourcePool[key] = created
                    while (sourcePool.size > MAX_POOLED_SOURCES) {
                        val iter = sourcePool.entries.iterator()
                        if (!iter.hasNext()) break
                        val eldest = iter.next().value
                        if (eldest === created) break
                        iter.remove()
                        eldest.evicted = true
                        if (eldest.activeLeases == 0 && !eldest.released) {
                            eldest.released = true
                            evictedIdle.add(eldest)
                        }
                    }
                    created
                }
            }
            duplicateToRelease?.let { runCatching { CFRelease(it.source) } }
            for (e in evictedIdle) {
                runCatching { CFRelease(e.source) }
            }
            return chosen
        } finally {
            if (!transferredToPool) {
                runCatching { CFRelease(src) }
            }
        }
    }

    private fun releaseSource(entry: PooledImageSource, invalidateOnError: Boolean = false) {
        var shouldRelease = false
        poolLock.withLock {
            if (invalidateOnError) {
                if (sourcePool[entry.key] === entry) {
                    sourcePool.remove(entry.key)
                }
                entry.evicted = true
            }
            entry.activeLeases = (entry.activeLeases - 1).coerceAtLeast(0)
            if (entry.evicted && entry.activeLeases == 0 && !entry.released) {
                entry.released = true
                shouldRelease = true
            }
        }
        if (shouldRelease) {
            runCatching { CFRelease(entry.source) }
        }
    }

    actual fun probeDimensions(path: Path): Pair<Int, Int>? {
        val pooled = acquireSource(path) ?: return null
        return try {
            if (pooled.isAnimated || pooled.width <= 0 || pooled.height <= 0) null
            else pooled.width to pooled.height
        } finally {
            releaseSource(pooled)
        }
    }

    private fun resolveSafeSampleSize(
        regionW: Int,
        regionH: Int,
        fullW: Int,
        fullH: Int,
        baseSample: Int
    ): Int {
        var s = baseSample.coerceAtLeast(1)
        val maxFullStripBytes = 32L * 1024L * 1024L
        while (s < 16) {
            val estW = (regionW / s).coerceAtLeast(1)
            val estH = (regionH / s).coerceAtLeast(1)
            val estBytes = estW.toLong() * estH.toLong() * 4L
            val fullWEst = (fullW / s).coerceAtLeast(1)
            val fullHEst = (fullH / s).coerceAtLeast(1)
            val fullBytes = fullWEst.toLong() * fullHEst.toLong() * 4L
            if (estW <= MAX_TILE_DIM_PX &&
                estH <= MAX_TILE_DIM_PX &&
                estBytes <= MAX_TILE_PIXELS_BYTES &&
                fullBytes <= maxFullStripBytes
            ) {
                break
            }
            s *= 2
        }
        return s
    }

    private fun createCgImageForSampleAndOrientation(
        pooled: PooledImageSource,
        effectiveSample: Int
    ): platform.CoreGraphics.CGImageRef? = autoreleasepool {
        val needsTransformOrScale = effectiveSample > 1 || pooled.orientation != 1
        val opts = CFDictionaryCreateMutable(
            null,
            4,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr
        ) ?: return@autoreleasepool null
        val cfMaxPx = if (needsTransformOrScale) {
            CFBridgingRetain(NSNumber(int = (maxOf(pooled.width, pooled.height) / effectiveSample).coerceAtLeast(1)))
        } else {
            null
        }
        try {
            CFDictionaryAddValue(opts, kCGImageSourceShouldCache, kCFBooleanFalse)
            if (needsTransformOrScale && cfMaxPx != null) {
                CFDictionaryAddValue(opts, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
                CFDictionaryAddValue(opts, kCGImageSourceCreateThumbnailWithTransform, kCFBooleanTrue)
                CFDictionaryAddValue(opts, kCGImageSourceThumbnailMaxPixelSize, cfMaxPx)
                CGImageSourceCreateThumbnailAtIndex(pooled.source, 0uL, opts as CFDictionaryRef)
            } else {
                CGImageSourceCreateImageAtIndex(pooled.source, 0uL, opts as CFDictionaryRef)
            }
        } finally {
            CFRelease(opts)
            if (cfMaxPx != null) CFRelease(cfMaxPx)
        }
    }

    private fun renderSubRectFromCgImage(
        cgImage: platform.CoreGraphics.CGImageRef,
        sourceW: Int,
        sourceH: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        colorSpace: platform.CoreGraphics.CGColorSpaceRef
    ): ImageBitmap? {
        var result: ImageBitmap? = null
        autoreleasepool {
            val decodedW = CGImageGetWidth(cgImage).toInt()
            val decodedH = CGImageGetHeight(cgImage).toInt()
            if (decodedW <= 0 || decodedH <= 0) return@autoreleasepool
            val scaleX = decodedW.toDouble() / sourceW.coerceAtLeast(1).toDouble()
            val scaleY = decodedH.toDouble() / sourceH.coerceAtLeast(1).toDouble()
            val cropL = floor(left.coerceIn(0, sourceW - 1) * scaleX).toInt().coerceIn(0, decodedW - 1)
            val cropT = floor(top.coerceIn(0, sourceH - 1) * scaleY).toInt().coerceIn(0, decodedH - 1)
            val cropR = kotlin.math.ceil(right.coerceIn(left + 1, sourceW) * scaleX).toInt().coerceIn(cropL + 1, decodedW)
            val cropB = kotlin.math.ceil(bottom.coerceIn(top + 1, sourceH) * scaleY).toInt().coerceIn(cropT + 1, decodedH)
            val sw = (cropR - cropL).coerceAtLeast(1)
            val sh = (cropB - cropT).coerceAtLeast(1)
            val rect = CGRectMake(cropL.toDouble(), cropT.toDouble(), sw.toDouble(), sh.toDouble())
            val cropped = CGImageCreateWithImageInRect(cgImage, rect) ?: return@autoreleasepool
            try {
                val bytesPerRow = sw * 4
                val pixels = ByteArray(bytesPerRow * sh)
                val bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big
                val drew = pixels.usePinned { pinned ->
                    val ctx = CGBitmapContextCreate(
                        data = pinned.addressOf(0),
                        width = sw.toULong(),
                        height = sh.toULong(),
                        bitsPerComponent = 8uL,
                        bytesPerRow = bytesPerRow.toULong(),
                        space = colorSpace,
                        bitmapInfo = bitmapInfo
                    ) ?: return@usePinned false
                    try {
                        CGContextDrawImage(ctx, CGRectMake(0.0, 0.0, sw.toDouble(), sh.toDouble()), cropped)
                        true
                    } finally {
                        CGContextRelease(ctx)
                    }
                }
                if (!drew) return@autoreleasepool
                val skiaBitmap = Bitmap()
                val info = ImageInfo(
                    width = sw,
                    height = sh,
                    colorType = ColorType.RGBA_8888,
                    alphaType = ColorAlphaType.PREMUL
                )
                skiaBitmap.installPixels(info, pixels, bytesPerRow)
                result = skiaBitmap.asComposeImageBitmap()
            } finally {
                CGImageRelease(cropped)
            }
        }
        return result
    }

    actual fun decodeRegionBatch(
        path: Path,
        slices: List<TileSliceRequest>,
        sampleSize: Int,
        hasAlpha: Boolean,
        shouldAbort: () -> Boolean
    ): Map<Int, ImageBitmap> {
        if (slices.isEmpty() || shouldAbort()) return emptyMap()
        val pooled = acquireSource(path) ?: return emptyMap()
        if (pooled.isAnimated) {
            releaseSource(pooled)
            return emptyMap()
        }
        var failed = false
        try {
            var maxSliceW = 1
            var maxSliceH = 1
            for (slice in slices) {
                val w = slice.right - slice.left
                val h = slice.bottom - slice.top
                if (w > maxSliceW) maxSliceW = w
                if (h > maxSliceH) maxSliceH = h
            }
            val safeSample = resolveSafeSampleSize(
                regionW = maxSliceW,
                regionH = maxSliceH,
                fullW = pooled.width,
                fullH = pooled.height,
                baseSample = sampleSize
            )
            val cgImage = createCgImageForSampleAndOrientation(pooled, safeSample) ?: return emptyMap()
            try {
                val colorSpace = sharedDeviceRgbColorSpace() ?: return emptyMap()
                val out = LinkedHashMap<Int, ImageBitmap>(slices.size)
                for (slice in slices) {
                    if (shouldAbort()) break
                    val bmp = renderSubRectFromCgImage(
                        cgImage = cgImage,
                        sourceW = pooled.width,
                        sourceH = pooled.height,
                        left = slice.left,
                        top = slice.top,
                        right = slice.right,
                        bottom = slice.bottom,
                        colorSpace = colorSpace
                    )
                    if (bmp != null) {
                        out[slice.index] = bmp
                    }
                }
                return out
            } finally {
                CGImageRelease(cgImage)
            }
        } catch (t: Throwable) {
            failed = true
            MetaLog.w("ImageIO batch decode failed for $path", t)
            return emptyMap()
        } finally {
            releaseSource(pooled, invalidateOnError = failed)
        }
    }

    actual fun decodeSingleRegion(
        path: Path,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        sampleSize: Int,
        hasAlpha: Boolean
    ): DecodedPlatformRegion? {
        val pooled = acquireSource(path) ?: return null
        if (pooled.isAnimated) {
            releaseSource(pooled)
            return null
        }
        val l = left.coerceIn(0, pooled.width - 1)
        val t = top.coerceIn(0, pooled.height - 1)
        val r = right.coerceIn(l + 1, pooled.width)
        val b = bottom.coerceIn(t + 1, pooled.height)
        val safeSample = resolveSafeSampleSize(
            regionW = r - l,
            regionH = b - t,
            fullW = pooled.width,
            fullH = pooled.height,
            baseSample = sampleSize
        )
        var failed = false
        try {
            val cgImage = createCgImageForSampleAndOrientation(pooled, safeSample) ?: return null
            try {
                val colorSpace = sharedDeviceRgbColorSpace() ?: return null
                val bmp = renderSubRectFromCgImage(
                    cgImage = cgImage,
                    sourceW = pooled.width,
                    sourceH = pooled.height,
                    left = l,
                    top = t,
                    right = r,
                    bottom = b,
                    colorSpace = colorSpace
                ) ?: return null
                return DecodedPlatformRegion(bmp, safeSample)
            } finally {
                CGImageRelease(cgImage)
            }
        } catch (err: Throwable) {
            failed = true
            MetaLog.w("ImageIO region decode failed for $path", err)
            return null
        } finally {
            releaseSource(pooled, invalidateOnError = failed)
        }
    }

    actual fun decodeTallStrip(path: Path): DecodedPlatformStrip? {
        val dims = probeDimensions(path) ?: return null
        val (width, height) = dims
        if (!TallStripTilingPolicy.shouldTile(width, height)) return null
        val sample = TallStripTilingPolicy.computeSampleSize(width)
        val slices = TallStripTilingPolicy.computeTileSlices(width, height)
        val reqs = slices.map { TileSliceRequest(it.index, it.left, it.top, it.right, it.bottom) }
        val map = decodeRegionBatch(path, reqs, sample, hasAlpha = true)
        if (map.size < reqs.size) return null
        val tiles = reqs.mapNotNull { map[it.index] }
        return if (tiles.size == reqs.size) DecodedPlatformStrip(width, height, tiles) else null
    }

    private fun readCfInt(dict: CFDictionaryRef, key: platform.CoreFoundation.CFStringRef?): Int {
        if (key == null) return 0
        val ref = CFDictionaryGetValue(dict, key) ?: return 0
        return memScoped {
            val outVar = alloc<IntVar>()
            outVar.value = 0
            CFNumberGetValue(ref as CFNumberRef, kCFNumberSInt32Type, outVar.ptr)
            outVar.value
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
actual object PlatformProxyDecoder {
    actual fun decodeFileProxyRgba(path: Path, maxDimPx: Int): RgbaProxyBitmap? {
        val rawPath = path.toString()
        if (rawPath.isBlank()) return null
        var result: RgbaProxyBitmap? = null
        autoreleasepool {
            val nsUrl = NSURL.fileURLWithPath(rawPath)
            val cfUrl = CFBridgingRetain(nsUrl) ?: return@autoreleasepool
            val src = try {
                CGImageSourceCreateWithURL(cfUrl as platform.CoreFoundation.CFURLRef, null)
            } finally {
                CFRelease(cfUrl)
            } ?: return@autoreleasepool
            try {
                result = decodeCgSourceProxy(src, maxDimPx)
            } finally {
                CFRelease(src)
            }
        }
        return result
    }

    actual fun decodeBytesProxyRgba(bytes: ByteArray, maxDimPx: Int): RgbaProxyBitmap? {
        if (bytes.isEmpty()) return null
        var result: RgbaProxyBitmap? = null
        autoreleasepool {
            val nsData = bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
            val cfData = CFBridgingRetain(nsData) ?: return@autoreleasepool
            try {
                val src = CGImageSourceCreateWithData(cfData as platform.CoreFoundation.CFDataRef, null)
                    ?: return@autoreleasepool
                try {
                    result = decodeCgSourceProxy(src, maxDimPx)
                } finally {
                    CFRelease(src)
                }
            } finally {
                CFRelease(cfData)
            }
        }
        return result
    }

    private fun decodeCgSourceProxy(src: CGImageSourceRef, maxDimPx: Int): RgbaProxyBitmap? {
        val safeMax = maxDimPx.coerceIn(32, 512)
        val opts = CFDictionaryCreateMutable(
            null,
            4,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr
        ) ?: return null
        val cfMaxPx = CFBridgingRetain(NSNumber(int = safeMax)) ?: run {
            CFRelease(opts)
            return null
        }
        val cgImg = try {
            CFDictionaryAddValue(opts, kCGImageSourceShouldCache, kCFBooleanFalse)
            CFDictionaryAddValue(opts, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
            CFDictionaryAddValue(opts, kCGImageSourceCreateThumbnailWithTransform, kCFBooleanTrue)
            CFDictionaryAddValue(opts, kCGImageSourceThumbnailMaxPixelSize, cfMaxPx)
            CGImageSourceCreateThumbnailAtIndex(src, 0uL, opts as CFDictionaryRef)
        } finally {
            CFRelease(opts)
            CFRelease(cfMaxPx)
        } ?: return null

        return try {
            val w = CGImageGetWidth(cgImg).toInt()
            val h = CGImageGetHeight(cgImg).toInt()
            if (w < 8 || h < 8) return null
            val bytesPerRow = w * 4
            val pixels = ByteArray(bytesPerRow * h)
            val colorSpace = sharedDeviceRgbColorSpace() ?: return null
            val bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big
            val drew = pixels.usePinned { pinned ->
                val ctx = CGBitmapContextCreate(
                    data = pinned.addressOf(0),
                    width = w.toULong(),
                    height = h.toULong(),
                    bitsPerComponent = 8uL,
                    bytesPerRow = bytesPerRow.toULong(),
                    space = colorSpace,
                    bitmapInfo = bitmapInfo
                ) ?: return@usePinned false
                try {
                    CGContextDrawImage(ctx, CGRectMake(0.0, 0.0, w.toDouble(), h.toDouble()), cgImg)
                    true
                } finally {
                    CGContextRelease(ctx)
                }
            }
            if (!drew) return null
            RgbaProxyBitmap(width = w, height = h, rgbaBytes = pixels)
        } finally {
            CGImageRelease(cgImg)
        }
    }
}
