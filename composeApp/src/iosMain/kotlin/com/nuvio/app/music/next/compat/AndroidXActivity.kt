package androidx.activity.result.contract

import android.content.Intent
import android.net.Uri

class ActivityResult(val resultCode: Int, val data: Intent?)

abstract class ActivityResultContract<I, O> {
    abstract fun fallback(): O
}

class ActivityResultContracts {
    class GetContent : ActivityResultContract<String, Uri?>() {
        override fun fallback(): Uri? = null
    }
    class OpenDocument : ActivityResultContract<Array<String>, Uri?>() {
        override fun fallback(): Uri? = null
    }
    class RequestPermission : ActivityResultContract<String, Boolean>() {
        override fun fallback(): Boolean = true
    }
    class StartActivityForResult : ActivityResultContract<Intent, ActivityResult>() {
        override fun fallback(): ActivityResult = ActivityResult(0, null)
    }
}
