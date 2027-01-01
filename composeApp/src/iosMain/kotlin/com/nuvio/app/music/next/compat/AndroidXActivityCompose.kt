package androidx.activity.compose

import com.nuvio.app.music.next.compat.HideFromSwift

import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.nuvio.app.core.ui.PlatformBackHandler

@Composable
@HideFromSwift
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    PlatformBackHandler(enabled = enabled, onBack = onBack)
}

@HideFromSwift
class ManagedActivityResultLauncher<I, O> internal constructor(
    private val launchBlock: (I) -> Unit,
) {
    fun launch(input: I) = launchBlock(input)
}

@Composable
@HideFromSwift
fun <I, O> rememberLauncherForActivityResult(
    contract: ActivityResultContract<I, O>,
    onResult: (O) -> Unit,
): ManagedActivityResultLauncher<I, O> {
    val latest = rememberUpdatedState(onResult)
    val latestContract = rememberUpdatedState(contract)
    return remember(contract) {
        ManagedActivityResultLauncher<I, O> {
            latest.value(latestContract.value.fallback())
        }
    }
}
