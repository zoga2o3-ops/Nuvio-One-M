package android.content

import com.nuvio.app.music.next.compat.HideFromSwift

@HideFromSwift
open class ContextWrapper(base: Context?) : Context() {
    val baseContext: Context? = base
}
