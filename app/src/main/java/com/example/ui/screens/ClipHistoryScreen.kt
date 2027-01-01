package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.ClipSourceType
import com.example.data.GeneratedClip
import com.example.data.formatTimecode
import com.example.media.SocialTarget
import com.example.ui.ClipsUiState
import com.example.ui.components.Interactive3DStudioCard
import com.example.ui.components.studio3DEntrance
import com.example.ui.theme.CoralPulse
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ViralAmber

private enum class HistoryFilter(val label: String) {
    ALL("All"),
    FAVORITES("Favorites"),
    FACE_TRACKED("Face Tracked"),
    CAPTIONED("Captioned"),
    UPLOAD("Uploads"),
    YOUTUBE("YouTube"),
    TIKTOK("TikTok"),
}

private enum class HistorySort(val label: String) {
    NEWEST("Newest"),
    TOP_VIRAL("Top Viral"),
    SHORTEST("Shortest"),
    LONGEST("Longest"),
}

@Composable
fun ClipHistoryScreen(
    clipsState: ClipsUiState,
    exportBusy: Boolean = false,
    onOpenClip: (GeneratedClip) -> Unit,
    onToggleFavorite: (GeneratedClip) -> Unit,
    onDownloadClip: (GeneratedClip) -> Unit,
    onBatchDownload: ((List<GeneratedClip>) -> Unit)? = null,
    onShareClip: (GeneratedClip, SocialTarget) -> Unit,
    onDeleteClip: (GeneratedClip) -> Unit,
    onCreateFirst: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilterName by rememberSaveable { mutableStateOf(HistoryFilter.ALL.name) }
    var activeSortName by rememberSaveable { mutableStateOf(HistorySort.NEWEST.name) }
    var clipPendingDelete by remember { mutableStateOf<GeneratedClip?>(null) }

    val activeFilter = HistoryFilter.entries.firstOrNull { it.name == activeFilterName } ?: HistoryFilter.ALL
    val activeSort = HistorySort.entries.firstOrNull { it.name == activeSortName } ?: HistorySort.NEWEST

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.history_title),
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.history_search_placeholder)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CoralPulse,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("history_search_input")
            )

            Spacer(Modifier.height(12.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(HistoryFilter.entries) { filter ->
                    FilterChip(
                        selected = filter == activeFilter,
                        onClick = { activeFilterName = filter.name },
                        label = { Text(filter.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CoralPulse.copy(alpha = 0.2f),
                            selectedLabelColor = CoralPulse
                        )
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Sort Chips Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Sort,
                    contentDescription = "Sort clips",
                    tint = ElectricCyan,
                    modifier = Modifier.size(16.dp)
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(HistorySort.entries) { sortOpt ->
                        FilterChip(
                            selected = sortOpt == activeSort,
                            onClick = { activeSortName = sortOpt.name },
                            label = { Text(sortOpt.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricCyan.copy(alpha = 0.22f),
                                selectedLabelColor = ElectricCyan
                            ),
                            modifier = Modifier.testTag("history_sort_${sortOpt.name}")
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            when (clipsState) {
                is ClipsUiState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = CoralPulse)
                    }
                }

                is ClipsUiState.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = clipsState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                is ClipsUiState.Success -> {
                    val filtered = remember(clipsState.clips, searchQuery, activeFilter, activeSort) {
                        val matching = clipsState.clips.filter { clip ->
                            val matchesSearch = searchQuery.isBlank() ||
                                clip.title.contains(searchQuery, ignoreCase = true) ||
                                clip.sourceLabel.contains(searchQuery, ignoreCase = true) ||
                                clip.hashtags.any { it.contains(searchQuery, ignoreCase = true) }
                            val matchesFilter = when (activeFilter) {
                                HistoryFilter.ALL -> true
                                HistoryFilter.FAVORITES -> clip.favorite
                                HistoryFilter.FACE_TRACKED -> clip.faceTrackingEnabled
                                HistoryFilter.CAPTIONED -> clip.captionsEnabled
                                HistoryFilter.UPLOAD -> clip.resolvedSourceType == ClipSourceType.UPLOAD
                                HistoryFilter.YOUTUBE -> clip.resolvedSourceType == ClipSourceType.YOUTUBE
                                HistoryFilter.TIKTOK -> clip.resolvedSourceType == ClipSourceType.TIKTOK
                            }
                            matchesSearch && matchesFilter
                        }
                        when (activeSort) {
                            HistorySort.NEWEST -> matching
                            HistorySort.TOP_VIRAL -> matching.sortedByDescending { it.viralScore }
                            HistorySort.SHORTEST -> matching.sortedBy { it.durationSec }
                            HistorySort.LONGEST -> matching.sortedByDescending { it.durationSec }
                        }
                    }

                    if (clipsState.clips.isEmpty()) {
                        EmptyHistoryView(
                            onCreateFirst = onCreateFirst,
                            modifier = Modifier.weight(1f)
                        )
                    } else if (filtered.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No clips match your current filter.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        if (onBatchDownload != null && filtered.size >= 2) {
                            OutlinedButton(
                                onClick = { onBatchDownload(filtered) },
                                enabled = !exportBusy,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp)
                                    .testTag("history_batch_save_button")
                            ) {
                                if (exportBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = ElectricCyan
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Saving clips to Gallery…", color = ElectricCyan)
                                } else {
                                    Icon(Icons.Filled.DownloadDone, null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Save All ${filtered.size} Clips to Gallery", color = ElectricCyan)
                                }
                            }
                        }
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(bottom = 24.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(filtered, key = { it.id }) { clip ->
                                HistoryClipCard(
                                    clip = clip,
                                    onOpen = { onOpenClip(clip) },
                                    onToggleFavorite = { onToggleFavorite(clip) },
                                    onDownload = { onDownloadClip(clip) },
                                    onShare = { onShareClip(clip, SocialTarget.SHARE_SHEET) },
                                    onRequestDelete = { clipPendingDelete = clip }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val pendingDelete = clipPendingDelete
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { clipPendingDelete = null },
            title = { Text(stringResource(R.string.history_delete_title)) },
            text = { Text(stringResource(R.string.history_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteClip(pendingDelete)
                        clipPendingDelete = null
                    }
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { clipPendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun EmptyHistoryView(
    onCreateFirst: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_empty_clips_1797057739030),
            contentDescription = stringResource(R.string.cd_empty_clips),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(width = 230.dp, height = 172.dp)
                .clip(RoundedCornerShape(22.dp))
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.history_empty_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.history_empty_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onCreateFirst,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = CoralPulse),
            modifier = Modifier.testTag("empty_create_first_button")
        ) {
            Text(stringResource(R.string.history_create_first))
        }
    }
}

@Composable
private fun HistoryClipCard(
    clip: GeneratedClip,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    Interactive3DStudioCard(
        accentGlow = if (clip.faceTrackingEnabled) ElectricCyan else CoralPulse,
        cornerRadius = 20.dp,
        onClick = onOpen,
        modifier = Modifier
            .fillMaxWidth()
            .studio3DEntrance(delayMillis = 25)
            .testTag("history_clip_card_${clip.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            // 9:16 Vertical Preview Thumb
            Box(
                modifier = Modifier
                    .width(84.dp)
                    .height(132.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                CoralPulse.copy(alpha = 0.28f),
                                MaterialTheme.colorScheme.surfaceVariant,
                                ElectricCyan.copy(alpha = 0.22f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (!clip.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = clip.thumbnailUrl,
                        contentDescription = clip.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = formatTimecode(clip.durationSec),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = CoralPulse.copy(alpha = 0.16f),
                        shape = CircleShape
                    ) {
                        Text(
                            text = "Viral ${clip.viralScore}/100 • ${clip.resolvedSourceType.label}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = CoralPulse,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = if (clip.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = stringResource(R.string.cd_favorite),
                            tint = if (clip.favorite) CoralPulse else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (clip.openingHook.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "Hook: \"${clip.openingHook}\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = ViralAmber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = clip.sourceLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (clip.faceTrackingEnabled) {
                        FeatureMiniBadge(Icons.Filled.CenterFocusStrong, "Face", ElectricCyan)
                    }
                    if (clip.captionsEnabled) {
                        FeatureMiniBadge(
                            Icons.Filled.ClosedCaption,
                            "${clip.resolvedCaptionStyle.badge} • ${clip.resolvedCaptionLanguage.code}",
                            ViralAmber
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${formatTimecode(clip.startTimeSec)}–${formatTimecode(clip.endTimeSec)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDownload, modifier = Modifier.size(38.dp)) {
                        Icon(
                            Icons.Filled.Download,
                            contentDescription = stringResource(R.string.preview_download),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onShare, modifier = Modifier.size(38.dp)) {
                        Icon(
                            Icons.Filled.Share,
                            contentDescription = stringResource(R.string.preview_share),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onRequestDelete, modifier = Modifier.size(38.dp)) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = stringResource(R.string.cd_delete_clip),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureMiniBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
) {
    Surface(
        color = tint.copy(alpha = 0.14f),
        shape = CircleShape
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
        }
    }
}
