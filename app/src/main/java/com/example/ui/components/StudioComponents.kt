package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.tts.ModelPackUiItem
import com.example.tts.PackTransferState
import com.example.ui.theme.StudioNumericFontFamily
import com.example.ui.theme.SuccessGreen
import java.util.Locale

@Composable
fun DisclosureBanner(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = "அறிவிப்பு",
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = stringResource(R.string.disclosure_banner),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
fun ModelPackCard(
    item: ModelPackUiItem,
    isActive: Boolean,
    onDownloadOrResume: () -> Unit,
    onPause: () -> Unit,
    onRedownload: () -> Unit,
    onDelete: () -> Unit,
    onSelect: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val def = item.definition
    val state = item.state
    val borderColor by animateColorAsState(
        targetValue = when {
            isActive -> MaterialTheme.colorScheme.primary
            state is PackTransferState.Error -> MaterialTheme.colorScheme.error
            state is PackTransferState.Installed -> SuccessGreen.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.outline
        },
        label = "packBorder"
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = def.titleTa,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = def.subtitleTa,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                PackStatusChip(state = state, isActive = isActive)
            }

            Text(
                text = "${def.licenseName} · ~${def.estimatedSizeMb} MB",
                style = MaterialTheme.typography.labelMedium,
                fontFamily = StudioNumericFontFamily,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            when (state) {
                is PackTransferState.Downloading -> {
                    val hasKnownTotal = state.totalBytes > 0L
                    val fraction = if (hasKnownTotal) {
                        (state.downloadedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (hasKnownTotal) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                        }
                        val dlMb = formatMb(state.downloadedBytes)
                        val totMb = if (hasKnownTotal) formatMb(state.totalBytes) else "?"
                        Text(
                            text = "${state.currentFileLabel} · $dlMb / $totMb MB (${(fraction * 100).toInt()}%)",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = StudioNumericFontFamily,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(
                            onClick = onPause,
                            modifier = Modifier.testTag("pause_pack_${def.id}")
                        ) {
                            Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.pack_pause))
                        }
                    }
                }

                is PackTransferState.Paused -> {
                    val dlMb = formatMb(state.downloadedBytes)
                    val totMb = formatMb(state.totalBytes)
                    Text(
                        text = "இடைநிறுத்தப்பட்டது: $dlMb / ~$totMb MB",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = StudioNumericFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onDownloadOrResume,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("resume_pack_${def.id}")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.pack_resume))
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_pack_${def.id}")
                        ) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.pack_delete))
                        }
                    }
                }

                PackTransferState.Verifying -> {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        text = stringResource(R.string.pack_verifying),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                PackTransferState.Extracting -> {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        text = stringResource(R.string.pack_extracting),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                is PackTransferState.Installed -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            tint = SuccessGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "SHA-256: ${state.manifest.modelSha256.take(12)}… · ${formatMb(state.manifest.totalBytes)} MB",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = StudioNumericFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onSelect != null && !isActive) {
                            Button(
                                onClick = onSelect,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("select_pack_${def.id}")
                            ) {
                                Text("தேர்வு செய்")
                            }
                        } else if (isActive) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "தற்போது செயலில் உள்ள குரல்",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onRedownload,
                            modifier = Modifier.testTag("redownload_pack_${def.id}")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.pack_redownload))
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_pack_${def.id}")
                        ) {
                            Icon(
                                Icons.Filled.DeleteOutline,
                                contentDescription = stringResource(R.string.pack_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                is PackTransferState.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = state.messageTa,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onDownloadOrResume,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("retry_pack_${def.id}"),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.canResume) stringResource(R.string.pack_resume) else "மீண்டும் முயற்சி")
                        }
                        if (state.canResume) {
                            IconButton(
                                onClick = onDelete,
                                modifier = Modifier.testTag("delete_pack_${def.id}")
                            ) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.pack_delete))
                            }
                        }
                    }
                }

                PackTransferState.NotInstalled -> {
                    Button(
                        onClick = onDownloadOrResume,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("download_pack_${def.id}")
                    ) {
                        Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.pack_download))
                    }
                }
            }
        }
    }
}

@Composable
private fun PackStatusChip(state: PackTransferState, isActive: Boolean) {
    val (label, bg, fg) = when {
        isActive && state is PackTransferState.Installed -> Triple(
            "செயலில்",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        state is PackTransferState.Installed -> Triple(
            stringResource(R.string.pack_installed),
            SuccessGreen.copy(alpha = 0.18f),
            SuccessGreen
        )
        state is PackTransferState.Error -> Triple(
            "பிழை",
            MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
            MaterialTheme.colorScheme.error
        )
        state is PackTransferState.Downloading -> Triple(
            "பதிவிறக்கம்",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        else -> Triple(
            stringResource(R.string.pack_not_installed),
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = bg
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (state is PackTransferState.Installed) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = fg
            )
        }
    }
}

@Composable
fun LiveWaveformBars(
    amplitudes: List<Float>,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(trackColor.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val barCount = 40
            val gap = 4.dp.toPx()
            val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)
            val midY = size.height / 2f

            for (i in 0 until barCount) {
                val amp = amplitudes.getOrNull(i) ?: 0.08f
                val barHeight = (amp.coerceIn(0.06f, 1f) * size.height).coerceAtLeast(4f)
                val x = i * (barWidth + gap)
                drawRoundRect(
                    color = if (i < amplitudes.size) activeColor else activeColor.copy(alpha = 0.25f),
                    topLeft = Offset(x, midY - barHeight / 2f),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }
    }
}

private fun formatMb(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f", mb)
}
