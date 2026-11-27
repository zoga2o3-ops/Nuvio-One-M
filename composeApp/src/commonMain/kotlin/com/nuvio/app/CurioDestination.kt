package com.nuvio.app

import androidx.compose.runtime.Composable
import com.nuvio.app.features.curio.CurioScreen
import com.nuvio.app.navigation.CurioRoute
import com.nuvio.app.navigation.NuvioNavigator

@Composable
internal fun CurioDestination(
    route: CurioRoute,
    navController: NuvioNavigator,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    CurioScreen(
        onBack = onBack,
        onPosterClick = navController::openPreview,
    )
}
