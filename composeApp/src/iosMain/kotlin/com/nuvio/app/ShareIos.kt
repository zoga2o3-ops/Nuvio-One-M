package com.nuvio.app

import android.content.Context

/** iOS system share sheet for plain text, matching the Android entry point used by the new Music screens. */
internal fun sharePlainText(context: Context, chooserTitle: String, text: String) {
    com.nuvio.app.music.shareMusicText(text = text, chooserTitle = chooserTitle)
}
