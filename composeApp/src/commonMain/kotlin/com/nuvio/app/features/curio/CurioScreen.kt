package com.nuvio.app.features.curio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioSectionLabel
import com.nuvio.app.core.ui.NuvioShelfSection
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.curio_dismissed
import nuvio.composeapp.generated.resources.curio_empty
import nuvio.composeapp.generated.resources.curio_empty_type
import nuvio.composeapp.generated.resources.curio_hide_hint
import nuvio.composeapp.generated.resources.curio_like
import nuvio.composeapp.generated.resources.curio_like_remove
import nuvio.composeapp.generated.resources.curio_liked
import nuvio.composeapp.generated.resources.curio_love
import nuvio.composeapp.generated.resources.curio_love_remove
import nuvio.composeapp.generated.resources.curio_loved
import nuvio.composeapp.generated.resources.curio_not_for_me
import nuvio.composeapp.generated.resources.curio_reaction_hint
import nuvio.composeapp.generated.resources.curio_reaction_removed
import nuvio.composeapp.generated.resources.curio_row_because
import nuvio.composeapp.generated.resources.curio_row_because_fallback
import nuvio.composeapp.generated.resources.curio_row_for_you
import nuvio.composeapp.generated.resources.curio_row_hidden_gems
import nuvio.composeapp.generated.resources.curio_row_new
import nuvio.composeapp.generated.resources.curio_row_trending
import nuvio.composeapp.generated.resources.curio_subtitle
import nuvio.composeapp.generated.resources.curio_surprise
import nuvio.composeapp.generated.resources.curio_title
import nuvio.composeapp.generated.resources.curio_what_did_you_think
import org.jetbrains.compose.resources.stringResource

private const val CURIO_SURPRISE_SEED_STRIDE = 7919

@Composable
fun CurioScreen(
    onBack: () -> Unit,
    onPosterClick: ((MetaPreview) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val profileId = ProfileRepository.activeProfileId
    val homeUiState by HomeRepository.uiState.collectAsStateWithLifecycle()
    val watchedUiState by WatchedRepository.uiState.collectAsStateWithLifecycle()
    val fullyWatchedSeriesKeys by WatchedRepository.fullyWatchedSeriesKeys.collectAsStateWithLifecycle()
    val progressUiState by WatchProgressRepository.uiState.collectAsStateWithLifecycle()

    val revision by CurioStateRepository.revision.collectAsStateWithLifecycle()
    val stored = remember(profileId, revision) { CurioStateRepository.current(profileId) }
    var deck by remember(profileId) { mutableStateOf<CurioDeck?>(null) }
    var loading by remember(profileId) { mutableStateOf(true) }
    var surpriseNonce by remember { mutableIntStateOf(0) }
    var contentType by remember { mutableStateOf(CurioContentType.All) }
    var reactionTarget by remember { mutableStateOf<CurioPick?>(null) }

    LaunchedEffect(Unit) {
        WatchedRepository.ensureLoaded()
        WatchProgressRepository.ensureLoaded()
    }

    val mood = stored.mood()
    LaunchedEffect(
        profileId,
        homeUiState.sections,
        watchedUiState.items,
        watchedUiState.watchedKeys,
        fullyWatchedSeriesKeys,
        progressUiState.entries,
        stored,
        surpriseNonce,
    ) {
        loading = true
        deck = CurioEngine.build(
            sections = homeUiState.sections,
            watchedItems = watchedUiState.items,
            watchedKeys = watchedUiState.watchedKeys,
            fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
            progressEntries = progressUiState.entries,
            dismissedKeys = stored.dismissedKeys(),
            reactions = stored.reactions(),
            mood = mood,
            rotationSeed = curioDayRotationSeed() + surpriseNonce * CURIO_SURPRISE_SEED_STRIDE,
            nowYear = curioCurrentYear(),
        )
        loading = false
    }

    fun commit(next: CurioStoredState) {
        CurioStateRepository.save(profileId, next)
    }

    NuvioScreen(modifier = modifier) {
        item(key = "curio_header") {
            NuvioScreenHeader(
                title = stringResource(Res.string.curio_title),
                onBack = onBack,
                actions = {
                    TextButton(onClick = { surpriseNonce++ }) {
                        Text(
                            text = stringResource(Res.string.curio_surprise),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.nuvio.colors.textPrimary,
                        )
                    }
                },
            )
        }

        item(key = "curio_moods") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(Res.string.curio_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.nuvio.colors.textMuted,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CurioContentType.entries.forEach { type ->
                        Chip(
                            label = curioTypeLabel(type),
                            selected = contentType == type,
                            onClick = { contentType = type },
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CurioMood.entries.forEach { option ->
                        Chip(
                            label = curioMoodLabel(option),
                            selected = mood == option,
                            onClick = { commit(stored.copy(mood = option.storageKey)) },
                        )
                    }
                }
                Text(
                    text = stringResource(Res.string.curio_reaction_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.nuvio.colors.textMuted,
                )
            }
        }

        when {
            loading -> item(key = "curio_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    NuvioLoadingIndicator()
                }
            }

            deck == null || deck?.rows.isNullOrEmpty() -> item(key = "curio_empty") {
                Text(
                    text = stringResource(Res.string.curio_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.nuvio.colors.textMuted,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }

            else -> {
                val currentDeck = deck!!
                val showMovies = contentType != CurioContentType.Series && currentDeck.movieRows.isNotEmpty()
                val showSeries = contentType != CurioContentType.Movies && currentDeck.seriesRows.isNotEmpty()
                if (!showMovies && !showSeries) {
                    item(key = "curio_empty_type") {
                        Text(
                            text = stringResource(Res.string.curio_empty_type),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.nuvio.colors.textMuted,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                } else {
                    if (showMovies) {
                        if (contentType == CurioContentType.All) {
                            item(key = "curio_movies_label") {
                                NuvioSectionLabel(text = curioTypeLabel(CurioContentType.Movies))
                            }
                        }
                        items(
                            items = currentDeck.movieRows,
                            key = { row -> "movie_${row.kind.name}" },
                        ) { row ->
                            CurioRowShelf(
                                row = row,
                                mood = mood,
                                onPosterClick = onPosterClick,
                                onLongPress = { reactionTarget = it },
                            )
                        }
                    }
                    if (showSeries) {
                        if (contentType == CurioContentType.All) {
                            item(key = "curio_series_label") {
                                NuvioSectionLabel(text = curioTypeLabel(CurioContentType.Series))
                            }
                        }
                        items(
                            items = currentDeck.seriesRows,
                            key = { row -> "series_${row.kind.name}" },
                        ) { row ->
                            CurioRowShelf(
                                row = row,
                                mood = mood,
                                onPosterClick = onPosterClick,
                                onLongPress = { reactionTarget = it },
                            )
                        }
                    }
                }
            }
        }

        item(key = "curio_hide_hint") {
            Text(
                text = stringResource(Res.string.curio_hide_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.nuvio.colors.textMuted,
                modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
            )
        }
    }

    reactionTarget?.let { pick ->
        CurioReactionDialog(
            pick = pick,
            stored = stored,
            onDismiss = { reactionTarget = null },
            onCommit = { next, message ->
                commit(next)
                reactionTarget = null
                NuvioToastController.show(message)
            },
        )
    }
}

@Composable
private fun CurioReactionDialog(
    pick: CurioPick,
    stored: CurioStoredState,
    onDismiss: () -> Unit,
    onCommit: (CurioStoredState, String) -> Unit,
) {
    val key = pick.item.stableCurioKey()
    val loved = key in stored.loved
    val liked = key in stored.liked
    val lovedMessage = stringResource(Res.string.curio_loved)
    val likedMessage = stringResource(Res.string.curio_liked)
    val removedMessage = stringResource(Res.string.curio_reaction_removed)
    val dismissedMessage = stringResource(Res.string.curio_dismissed)

    DialogSurface(
        onDismissRequest = onDismiss,
        title = pick.item.name,
        message = stringResource(Res.string.curio_what_did_you_think),
    ) {
        DialogButton(
            text = stringResource(if (loved) Res.string.curio_love_remove else Res.string.curio_love),
            onClick = {
                onCommit(
                    stored.withReaction(key, CurioReactionAction.ToggleLove),
                    if (loved) removedMessage else lovedMessage,
                )
            },
            modifier = Modifier.fillMaxWidth(),
            style = if (loved) DialogButtonStyle.Secondary else DialogButtonStyle.Primary,
        )
        DialogButton(
            text = stringResource(if (liked) Res.string.curio_like_remove else Res.string.curio_like),
            onClick = {
                onCommit(
                    stored.withReaction(key, CurioReactionAction.ToggleLike),
                    if (liked) removedMessage else likedMessage,
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.curio_not_for_me),
                onClick = {
                    onCommit(
                        stored.withReaction(key, CurioReactionAction.Hide),
                        dismissedMessage,
                    )
                },
                style = DialogButtonStyle.Destructive,
            )
            DialogButton(
                text = stringResource(Res.string.action_cancel),
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun CurioRowShelf(
    row: CurioRow,
    mood: CurioMood,
    onPosterClick: ((MetaPreview) -> Unit)?,
    onLongPress: (CurioPick) -> Unit,
) {
    NuvioShelfSection(
        title = curioRowTitle(row, mood),
        entries = row.picks,
        rowContentPadding = PaddingValues(horizontal = 0.dp),
        key = { pick -> pick.item.stableCurioKey() },
    ) { pick ->
        CurioPosterCard(
            pick = pick,
            onClick = onPosterClick?.let { { it(pick.item) } },
            onLongClick = { onLongPress(pick) },
        )
    }
}

@Composable
private fun curioRowTitle(row: CurioRow, mood: CurioMood): String = when (row.kind) {
    CurioRowKind.PickedForYou -> if (mood == CurioMood.ForYou) {
        stringResource(Res.string.curio_row_for_you)
    } else {
        curioMoodLabel(mood)
    }
    CurioRowKind.BecauseYouWatched -> row.seedName
        ?.let { stringResource(Res.string.curio_row_because, it) }
        ?: stringResource(Res.string.curio_row_because_fallback)
    CurioRowKind.HiddenGems -> stringResource(Res.string.curio_row_hidden_gems)
    CurioRowKind.NewForYou -> stringResource(Res.string.curio_row_new)
    CurioRowKind.TrendingForYou -> stringResource(Res.string.curio_row_trending)
}
