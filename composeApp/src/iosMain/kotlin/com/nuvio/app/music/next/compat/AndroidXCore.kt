package androidx.core.content

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context
import android.net.Uri
import java.io.File

@HideFromSwift
object ContextCompat {
    fun checkSelfPermission(context: Context, permission: String): Int = 0
}

@HideFromSwift
object FileProvider {
    fun getUriForFile(context: Context, authority: String, file: File): Uri = Uri.fromFile(file)
}
