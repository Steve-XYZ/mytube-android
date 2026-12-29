package com.mytube.android.ui.browser

import android.app.Activity
import android.os.Bundle

/** Resolves like a browser on a browserless emulator. Never reads or loads a URL. */
class OfflineBrowser : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
