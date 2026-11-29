package dev.ivo.droiddrop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How many of the newest received files the main screen lists; View all shows the rest. */
private const val RECENT_FILES = 4

@Composable
fun MainScreen(
    state: ConnectionState,
    paired: Boolean,
    phoneCode: String,
    currentVersion: String,
    updateState: UpdateUiState,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: (UpdateManifest) -> Unit,
    onDismissUpdate: (UpdateManifest) -> Unit,
    onPair: () -> Unit,
    onSendFiles: () -> Unit,
    onSendClipboard: () -> Unit,
    onUnpair: () -> Unit,
    onAllowBackground: () -> Unit,
    holdClips: Boolean,
    onHoldClipsChange: (Boolean) -> Unit,
    onViewAll: () -> Unit,
    received: List<ReceivedFile>?,
    nowMillis: Long,
    onOpen: (ReceivedFile) -> Unit,
    onActions: (ReceivedFile) -> Unit,
) {
    Scaffold { insets ->
        val direction = LocalLayoutDirection.current
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = insets.calculateStartPadding(direction) + 16.dp,
                top = insets.calculateTopPadding(),
                end = insets.calculateEndPadding(direction) + 16.dp,
                bottom = insets.calculateBottomPadding() + 24.dp,
            ),
        ) {
            item {
                Text(
                    "DroidDrop",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 20.dp),
                )
            }
            item { StatusCard(state, paired, onPair, onSendFiles, onSendClipboard) }
            if (shouldRenderUpdateBanner(updateState)) {
                item {
                    UpdateBannerCard(
                        state = updateState,
                        onDownload = onDownloadUpdate,
                        onDismiss = onDismissUpdate,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }

            item { SectionHeader("This phone") }
            val settings = if (paired) 5 else 4
            item {
                SegmentRow(index = 0, count = settings, minHeight = 64.dp) {
                    RowIcon(R.drawable.ic_phone)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Phone code", style = MaterialTheme.typography.bodyLarge)
                        // Selectable so the automatic clipboard send can be tried on a device.
                        SelectionContainer {
                            Text(
                                phoneCode,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item {
                SegmentRow(index = 1, count = settings, onClick = onAllowBackground) {
                    RowIcon(R.drawable.ic_battery)
                    Text("Allow running in background", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    RowIcon(R.drawable.ic_chevron_right, size = 20.dp)
                }
            }
            item {
                SegmentRow(index = 2, count = settings, minHeight = 64.dp, checked = holdClips, onToggle = onHoldClipsChange) {
                    RowIcon(R.drawable.ic_clipboard)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                        Text("Hold Mac clips while locked", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Only the latest copy from your Mac reaches the clipboard when you unlock, " +
                                "so it doesn't fill up with every copy.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = holdClips, onCheckedChange = null) // the row handles the toggle
                }
            }
            item {
                val subtitle = when (updateState) {
                    UpdateUiState.Checking -> "Checking for updates…"
                    is UpdateUiState.Available -> "Version ${updateState.manifest.version} available"
                    is UpdateUiState.Downloading -> "Downloading ${(updateState.progress * 100).toInt()}%…"
                    is UpdateUiState.Error -> "Version $currentVersion · Check failed"
                    UpdateUiState.Idle -> "Version $currentVersion"
                }
                SegmentRow(index = 3, count = settings, minHeight = 64.dp, onClick = onCheckUpdates) {
                    RowIcon(R.drawable.ic_update)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                        Text("App updates", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    RowIcon(R.drawable.ic_chevron_right, size = 20.dp)
                }
            }
            if (paired) {
                item {
                    SegmentRow(index = 4, count = settings, onClick = onUnpair) {
                        RowIcon(R.drawable.ic_unlink, tint = MaterialTheme.colorScheme.error)
                        Text("Unpair", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 4.dp).heightIn(min = 40.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Received", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    if (!received.isNullOrEmpty()) TextButton(onClick = onViewAll) { Text("View all") }
                }
            }
            // Null until the first query returns: show nothing rather than a "nothing here" that may be wrong.
            ReceivedFileText.placeholder(loaded = received != null, empty = received.isNullOrEmpty())?.let { text ->
                item { EmptyReceived(text) }
            }
            // One "now" for the whole list (stamped at the last refresh), so rows agree on Today and Yesterday.
            val files = received.orEmpty().take(RECENT_FILES)
            itemsIndexed(files, key = { _, file -> file.uri }) { index, file ->
                ReceivedFileRow(file, nowMillis, onOpen, onActions, index = index, count = files.size)
            }
        }
    }
}

private fun shouldRenderUpdateBanner(state: UpdateUiState): Boolean = when (state) {
    is UpdateUiState.Available -> state.showBanner
    is UpdateUiState.Downloading -> true
    is UpdateUiState.Error -> state.manifest != null
    UpdateUiState.Idle, UpdateUiState.Checking -> false
}

@Composable
private fun UpdateBannerCard(
    state: UpdateUiState,
    onDownload: (UpdateManifest) -> Unit,
    onDismiss: (UpdateManifest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val manifest = when (state) {
        is UpdateUiState.Available -> state.manifest
        is UpdateUiState.Downloading -> state.manifest
        is UpdateUiState.Error -> state.manifest ?: return
        else -> return
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RowIcon(R.drawable.ic_update, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(
                    "Update available · v${manifest.version}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            if (manifest.notes.isNotBlank()) {
                val notesScroll = rememberScrollState()
                val scrollbarColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.35f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.25f))
                        .drawWithContent {
                            drawContent()
                            val max = notesScroll.maxValue
                            if (max > 0) {
                                val pad = 6.dp.toPx()
                                val trackHeight = (size.height - pad * 2).coerceAtLeast(0f)
                                val contentHeight = size.height + max
                                val thumbHeight = (trackHeight * (size.height / contentHeight))
                                    .coerceIn(24.dp.toPx().coerceAtMost(trackHeight), trackHeight)
                                val thumbTop = pad + (notesScroll.value.toFloat() / max) * (trackHeight - thumbHeight)
                                val width = 3.dp.toPx()
                                drawRoundRect(
                                    color = scrollbarColor,
                                    topLeft = Offset(size.width - width - 4.dp.toPx(), thumbTop),
                                    size = Size(width, thumbHeight),
                                    cornerRadius = CornerRadius(width / 2f, width / 2f),
                                )
                            }
                        },
                ) {
                    Text(
                        manifest.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(notesScroll)
                            .padding(start = 12.dp, top = 10.dp, end = 14.dp, bottom = 10.dp),
                    )
                }
            }
            when (state) {
                is UpdateUiState.Downloading -> {
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Downloading… ${(state.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                is UpdateUiState.Error -> {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onDownload(manifest) }) { Text("Retry") }
                        TextButton(onClick = { onDismiss(manifest) }) { Text("Later") }
                    }
                }
                is UpdateUiState.Available -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onDownload(manifest) }) { Text("Update") }
                        TextButton(onClick = { onDismiss(manifest) }) { Text("Later") }
                    }
                }
                else -> Unit
            }
        }
    }
}

/** What the phone is doing, with the actions that make sense in that state. */
@Composable
private fun StatusCard(
    state: ConnectionState,
    paired: Boolean,
    onPair: () -> Unit,
    onSendFiles: () -> Unit,
    onSendClipboard: () -> Unit,
) {
    val showPair = !paired || state is ConnectionState.Failed
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusBadge(state)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(state.describe(), style = MaterialTheme.typography.titleMedium, fontSize = 18.sp, lineHeight = 24.sp)
                    state.hint()?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            // Buttons share a row while they fit and wrap on narrow screens or large fonts; each fills its row.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val wide = Modifier.weight(1f).height(48.dp)
                val padding = PaddingValues(horizontal = 16.dp)
                if (showPair) {
                    Button(onClick = onPair, modifier = wide, contentPadding = padding) {
                        ButtonLabel(R.drawable.ic_qr_scan, if (paired) "Pair again" else "Pair with Mac")
                    }
                }
                if (paired && showPair) {
                    FilledTonalButton(onClick = onSendFiles, modifier = wide, contentPadding = padding) {
                        ButtonLabel(R.drawable.ic_upload, "Send files")
                    }
                } else if (paired) {
                    Button(onClick = onSendFiles, modifier = wide, contentPadding = padding) { ButtonLabel(R.drawable.ic_upload, "Send files") }
                }
                if (paired) {
                    FilledTonalButton(onClick = onSendClipboard, modifier = wide, contentPadding = padding) {
                        ButtonLabel(R.drawable.ic_clipboard, "Send clipboard")
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(state: ConnectionState) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (state) {
        is ConnectionState.Connected -> colors.primaryContainer to colors.onPrimaryContainer
        is ConnectionState.Failed -> colors.errorContainer to colors.onErrorContainer
        else -> colors.secondaryContainer to colors.onSecondaryContainer
    }
    Box(
        modifier = Modifier.size(48.dp).clip(CircleShape).background(container),
        contentAlignment = Alignment.Center,
    ) {
        when (state) {
            is ConnectionState.Connected -> Icon(painterResource(R.drawable.ic_laptop), contentDescription = null, tint = content)
            is ConnectionState.Pairing, is ConnectionState.Searching ->
                CircularProgressIndicator(modifier = Modifier.size(22.dp), color = content, strokeWidth = 2.5.dp)
            ConnectionState.Unpaired -> Icon(painterResource(R.drawable.ic_qr_scan), contentDescription = null, tint = content)
            is ConnectionState.Failed -> Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = content)
        }
    }
}

@Composable
private fun ButtonLabel(icon: Int, text: String) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
    // No soft wrap: a label that does not fit moves its button to the next row instead of wrapping to its first word.
    Text(text, modifier = Modifier.padding(start = 8.dp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
fun EmptyReceived(text: String) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                RowIcon(R.drawable.ic_inbox)
            }
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun RowIcon(icon: Int, size: Dp = 24.dp, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(size))
}

/**
 * One row of a grouped list: rows sit 2dp apart and only the group's outer corners are rounded. Clickable when
 * [onClick] is set, with optional press-and-hold via [onLongClick].
 */
@Composable
fun SegmentRow(
    index: Int,
    count: Int,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    minHeight: Dp = 56.dp,
    /** With [onToggle], the whole row is one switch for accessibility (TalkBack reads label, text and state once). */
    checked: Boolean = false,
    onToggle: ((Boolean) -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    require(onLongClick == null || onClick != null) { "SegmentRow requires onClick when onLongClick is set" }
    val clickModifier = when {
        onClick != null && onLongClick != null -> Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
        )
        onClick != null -> Modifier.clickable(onClick = onClick)
        else -> Modifier
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = if (index < count - 1) 2.dp else 0.dp)
            .clip(segmentShape(index, count))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(clickModifier)
            .then(if (onToggle != null) Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onToggle) else Modifier)
            .heightIn(min = minHeight)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Only a grouped list's outer corners are rounded. */
fun segmentShape(index: Int, count: Int): Shape {
    val top = if (index == 0) 20.dp else 0.dp
    val bottom = if (index == count - 1) 20.dp else 0.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
}
