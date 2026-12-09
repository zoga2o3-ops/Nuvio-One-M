package com.nuvio.app

import androidx.compose.runtime.Composable
import com.nuvio.app.features.curio.CurioScreen
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.navigation.CurioRoute
import com.nuvio.app.navigation.NuvioNavigator

@Composable
internal fun CurioDestination(
    route: CurioRoute,
    navController: NuvioNavigator,
    onPlaySources: (MetaPreview) -> Unit = {},
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    CurioScreen(
        onBack = onBack,
        onPosterClick = navController::openPreview,
        onPlaySources = onPlaySources,
    )
}
