package com.kana.meta

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

class CopyToClipboardActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent?.dataString
        if (!text.isNullOrBlank()) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (clipboard != null) {
                try {
                    clipboard.setPrimaryClip(ClipData.newPlainText("Meta URL", text))
                    Toast.makeText(this, R.string.link_copied_to_clipboard, Toast.LENGTH_SHORT).show()
                } catch (_: SecurityException) {
                    Toast.makeText(this, "Clipboard access denied by system", Toast.LENGTH_SHORT).show()
                } catch (_: RuntimeException) {
                    Toast.makeText(this, "Unable to copy link to clipboard", Toast.LENGTH_SHORT).show()
                }
            }
        }
        finish()
    }
}
