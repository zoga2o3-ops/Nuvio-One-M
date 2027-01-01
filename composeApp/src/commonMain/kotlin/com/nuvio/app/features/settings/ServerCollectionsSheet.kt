package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.servers.ServerConnection
import com.nuvio.app.features.servers.ServerLibrary
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.features.servers.message
import com.nuvio.app.features.servers.serverFailure
import kotlinx.coroutines.CancellationException
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.servers_collections
import nuvio.composeapp.generated.resources.servers_collections_none
import nuvio.composeapp.generated.resources.servers_collections_note
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** Every collection of a server; the ones switched on have their own row on Home. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServerCollectionsSheet(connection: ServerConnection, isTablet: Boolean, onDismiss: () -> Unit) {
    var all by remember { mutableStateOf<List<ServerLibrary>?>(null) }
    val rows = connection.libraries.filter { it.isCollectionRow }
    LaunchedEffect(connection.id) {
        try {
            val found = ServerRepository.collections(connection.id)
            // One that is gone from the server can still be switched off.
            all = rows.filter { row -> found.none { it.id == row.id } } + found
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            NuvioToastController.show(getString(error.serverFailure().message()))
            onDismiss()
        }
    }
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val colors = MaterialTheme.nuvio.colors
        val list = all
        Text(stringResource(Res.string.servers_collections), Modifier.padding(horizontal = 20.dp), color = colors.textPrimary, style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(if (list?.isEmpty() == true) Res.string.servers_collections_none else Res.string.servers_collections_note),
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium,
        )
        if (list == null) Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { NuvioLoadingIndicator() }
        else LazyColumn(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            items(list, key = { it.id }) { collection ->
                SettingsSwitchRow(
                    title = collection.name,
                    checked = rows.any { it.id == collection.id },
                    isTablet = isTablet,
                    onCheckedChange = { ServerRepository.setCollectionRow(connection.id, collection, it) },
                )
            }
        }
    }
}
