package com.kana.meta.platform

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font as SkikoFont
import com.kana.meta.MetaIosRuntimeBridge
import kotlinx.cinterop.ExperimentalForeignApi
import okio.Path
import okio.Path.Companion.toPath
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIPresentationController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.UIKit.presentationController
import platform.UniformTypeIdentifiers.UTTypeFont
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

private var activeFontPickerDelegate: NSObject? = null

actual object PlatformCustomFontLoader {
    actual fun loadFontFamilyFromBytes(identity: String, bytes: ByteArray): FontFamily? {
        if (bytes.size < 64) return null
        return runCatching {
            val data = Data.makeFromBytes(bytes)
            val typeface = try {
                FontMgr.default.makeFromData(data)
            } finally {
                data.close()
            } ?: return null
            typeface.close()
            FontFamily(SkikoFont(identity = identity, data = bytes))
        }.getOrNull()
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun presentFontImportPicker(onPicked: (pickedPath: Path?, originalName: String?) -> Unit) {
        dispatch_async(dispatch_get_main_queue()) {
            val top = findFontTopViewController()
            if (top == null) {
                onPicked(null, null)
                return@dispatch_async
            }
            val picker = UIDocumentPickerViewController(
                forOpeningContentTypes = listOf(UTTypeFont),
                asCopy = true
            )
            picker.popoverPresentationController?.let { pop ->
                pop.sourceView = top.view
            }
            MetaIosRuntimeBridge.beginSystemModalOrAuth()
            val lock = PlatformLock()
            var finished = false
            fun finishOnce(path: Path?, originalName: String?) {
                val shouldDispatch = lock.withLock {
                    if (finished) false else {
                        finished = true
                        true
                    }
                }
                if (shouldDispatch) {
                    activeFontPickerDelegate = null
                    MetaIosRuntimeBridge.endSystemModalOrAuth()
                    onPicked(path, originalName)
                }
            }
            val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol, UIAdaptivePresentationControllerDelegateProtocol {
                override fun documentPicker(
                    controller: UIDocumentPickerViewController,
                    didPickDocumentsAtURLs: List<*>
                ) {
                    val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL
                    if (url == null) {
                        finishOnce(null, null)
                        return
                    }
                    val accessed = url.startAccessingSecurityScopedResource()
                    try {
                        val srcPath = url.path
                        val displayName = url.lastPathComponent
                        if (srcPath != null) {
                            val ext = displayName?.substringAfterLast('.', "")?.lowercase().orEmpty()
                            val safeExt = when (ext) {
                                "otf", "ttc", "ttf" -> ".$ext"
                                else -> ".ttf"
                            }
                            val dst = "${NSTemporaryDirectory().trimEnd('/')}/meta_font_import_${PlatformTime.currentTimeMillis()}$safeExt"
                            val fm = NSFileManager.defaultManager
                            if (fm.fileExistsAtPath(dst)) {
                                fm.removeItemAtPath(dst, error = null)
                            }
                            if (fm.copyItemAtPath(srcPath, toPath = dst, error = null)) {
                                finishOnce(dst.toPath(), displayName)
                                return
                            }
                        }
                        finishOnce(null, null)
                    } finally {
                        if (accessed) {
                            url.stopAccessingSecurityScopedResource()
                        }
                    }
                }

                override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                    finishOnce(null, null)
                }

                override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
                    finishOnce(null, null)
                }
            }
            activeFontPickerDelegate = delegate
            picker.delegate = delegate
            picker.presentationController?.delegate = delegate
            top.presentViewController(picker, animated = true, completion = null)
        }
    }

    private fun findFontTopViewController(): UIViewController? {
        for (scene in UIApplication.sharedApplication.connectedScenes) {
            val ws = scene as? UIWindowScene ?: continue
            val root = (ws.windows.firstOrNull { (it as? UIWindow)?.isKeyWindow() == true } as? UIWindow)
                ?.rootViewController
                ?: (ws.windows.firstOrNull() as? UIWindow)?.rootViewController
                ?: continue
            var top = root
            while (top.presentedViewController != null) {
                top = top.presentedViewController!!
            }
            return top
        }
        return null
    }
}
