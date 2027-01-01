package android.widget

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context

@HideFromSwift
class Toast private constructor() {
    fun show() {}
    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1
        fun makeText(context: Context, text: CharSequence, duration: Int): Toast = Toast()
        fun makeText(context: Context, resId: Int, duration: Int): Toast = Toast()
    }
}
