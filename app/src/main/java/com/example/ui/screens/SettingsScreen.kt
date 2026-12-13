package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SettingsVoice
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.tts.MemorySnapshot
import com.example.ui.components.DisclosureBanner
import com.example.ui.theme.StudioNumericFontFamily

@Composable
fun SettingsScreen(
    memorySnapshot: MemorySnapshot,
    installedCount: Int,
    profileCount: Int,
    onRefreshMemory: () -> Unit,
    onReleaseEngine: () -> Unit,
    onOpenModelPacks: () -> Unit,
    onOpenVoices: () -> Unit,
    onOpenCredits: () -> Unit
) {
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        onRefreshMemory()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Filled.Memory,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.settings_memory_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    val memRatio = (memorySnapshot.estimatedAppTotalMb.toFloat() / memorySnapshot.budgetLimitMb.toFloat())
                        .coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { memRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        text = "செயலி: ${memorySnapshot.estimatedAppTotalMb} / ${memorySnapshot.budgetLimitMb} MB · இலவச RAM: ${memorySnapshot.systemAvailableMb} / ${memorySnapshot.systemTotalMb} MB",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = StudioNumericFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedButton(
                        onClick = onReleaseEngine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("release_engine_btn")
                    ) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_release_engine))
                    }
                }
            }
        }

        item {
            SettingsRowCard(
                icon = Icons.Filled.DownloadForOffline,
                title = stringResource(R.string.pack_manager_title),
                subtitle = "$installedCount தொகுப்புகள் நிறுவப்பட்டுள்ளன · பதிவிறக்கம் / நீக்கு / மீண்டும் பதிவிறக்கு",
                testTag = "settings_model_packs_row",
                onClick = onOpenModelPacks
            )
        }

        item {
            SettingsRowCard(
                icon = Icons.Filled.RecordVoiceOver,
                title = stringResource(R.string.voices_title),
                subtitle = "$profileCount உள்ளூர் குரல் சுயவிவரங்கள் (Room DB)",
                testTag = "settings_voices_row",
                onClick = onOpenVoices
            )
        }

        item {
            SettingsRowCard(
                icon = Icons.Filled.SettingsVoice,
                title = stringResource(R.string.settings_system_tts),
                subtitle = "பிற வாசிப்புச் செயலிகளில் குரல் ஸ்டுடியோவை இயல்புநிலை TTS ஆகத் தேர்ந்தெடுக்கவும்",
                testTag = "settings_system_tts_row",
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            )
        }

        item {
            SettingsRowCard(
                icon = Icons.Filled.Gavel,
                title = "${stringResource(R.string.settings_about)} & ${stringResource(R.string.settings_licenses)}",
                subtitle = "sherpa-onnx · MMS-TTS · ONNX Runtime உரிமங்கள்",
                testTag = "settings_credits_row",
                onClick = onOpenCredits
            )
        }

        item {
            DisclosureBanner()
        }
    }
}

@Composable
private fun SettingsRowCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
