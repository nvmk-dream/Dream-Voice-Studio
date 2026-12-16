package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.db.VoiceProfile
import com.example.service.PlaybackPhase
import com.example.service.PlaybackUiState
import com.example.tts.ModelPackUiItem
import com.example.tts.TamilTextSplitter
import com.example.ui.components.DisclosureBanner
import com.example.ui.theme.StudioNumericFontFamily
import com.example.ui.theme.SuccessGreen
import java.util.Locale
import kotlin.math.roundToInt

private val SampleTamilTexts = listOf(
    "வணக்கம்! இன்று காலை 8 மணிக்கு நம்ம ஸ்டுடியோ ஆஃப்லைனில் அருமையா வேலை செய்கிறது.",
    "தமிழ் மொழி மிகவும் இனிமையானது! நீங்கள் கொடுக்கும் வாக்கியங்கள் இயல்பான பேச்சு வழக்கில் ஒலிக்கும்.",
    "இப்போது நேரம் சரியாக 9:30. இந்த புதிய AI குரல் உங்களுக்குப் பிடித்துள்ளதா?"
)

@Composable
fun GenerateScreen(
    installedPacks: List<ModelPackUiItem>,
    activePackId: String?,
    voiceProfiles: List<VoiceProfile>,
    selectedProfileId: Long?,
    speed: Float,
    spokenStyle: Boolean,
    playbackState: PlaybackUiState,
    onSelectPack: (String) -> Unit,
    onSelectProfile: (Long?) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSpokenStyleChange: (Boolean) -> Unit,
    onGenerate: (String) -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onSaveWav: (android.net.Uri) -> Unit,
    onBuildShareIntent: () -> Intent?
) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var pendingGenerate by remember { mutableStateOf(false) }

    val sentenceCount = remember(text) { TamilTextSplitter.splitIntoSentences(text).size }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        if (pendingGenerate) {
            pendingGenerate = false
            onGenerate(text)
        }
    }

    val saveWavLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/wav")
    ) { uri ->
        if (uri != null) {
            onSaveWav(uri)
        }
    }

    val isBusy = playbackState.phase == PlaybackPhase.SYNTHESIZING_AND_PLAYING ||
        playbackState.phase == PlaybackPhase.PLAYING_CACHED ||
        playbackState.phase == PlaybackPhase.PAUSED

    val hasWavOutput = playbackState.synthesizedWavFile?.exists() == true

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            DisclosureBanner()
        }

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
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.generate_text_label),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = "$sentenceCount வாக்கியங்கள்",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = StudioNumericFontFamily,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = { Text(stringResource(R.string.generate_text_hint)) },
                        minLines = 4,
                        maxLines = 8,
                        trailingIcon = {
                            if (text.isNotEmpty()) {
                                IconButton(
                                    onClick = { text = "" },
                                    modifier = Modifier.testTag("clear_text_btn")
                                ) {
                                    Icon(
                                        Icons.Filled.Clear,
                                        contentDescription = stringResource(R.string.generate_clear)
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("generate_text_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SampleTamilTexts.forEachIndexed { idx, sample ->
                            AssistChip(
                                onClick = { text = sample },
                                label = { Text("மாதிரி ${idx + 1}") },
                                modifier = Modifier.testTag("sample_chip_${idx + 1}")
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.generate_voice_label),
                        style = MaterialTheme.typography.titleMedium
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        installedPacks.forEach { pack ->
                            val selected = pack.definition.id == activePackId
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectPack(pack.definition.id) },
                                label = { Text(pack.definition.titleTa) },
                                modifier = Modifier.testTag("voice_chip_${pack.definition.id}")
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.generate_profile_label),
                        style = MaterialTheme.typography.titleSmall
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedProfileId == null,
                            onClick = { onSelectProfile(null) },
                            label = { Text(stringResource(R.string.generate_profile_default)) },
                            modifier = Modifier.testTag("profile_chip_default")
                        )
                        voiceProfiles.forEach { profile ->
                            val isSelected = profile.id == selectedProfileId
                            val pitchText = if (profile.f0Median > 0f) " · ${profile.f0Median.roundToInt()} Hz" else ""
                            FilterChip(
                                selected = isSelected,
                                onClick = { onSelectProfile(profile.id) },
                                label = {
                                    Text(
                                        text = "${profile.name}$pitchText",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 220.dp)
                                    )
                                },
                                modifier = Modifier.testTag("profile_chip_${profile.id}")
                            )
                        }
                    }

                    val activeProfile = remember(voiceProfiles, selectedProfileId) {
                        voiceProfiles.find { it.id == selectedProfileId }
                    }
                    if (activeProfile != null) {
                        if (activeProfile.needsReimport) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                                modifier = Modifier.testTag("generate_reimport_banner")
                            ) {
                                Text(
                                    text = stringResource(R.string.voices_reimport_banner),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp)
                                )
                            }
                        } else if (activeProfile.f0Median > 0f) {
                            Text(
                                text = stringResource(R.string.voices_pitch_hz, activeProfile.f0Median.roundToInt()),
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = StudioNumericFontFamily,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("generate_selected_pitch")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Filled.Speed,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.generate_speed_label),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = String.format(Locale.US, "%.1fx", speed),
                                style = MaterialTheme.typography.labelLarge,
                                fontFamily = StudioNumericFontFamily,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Slider(
                        value = speed,
                        onValueChange = { raw ->
                            val snapped = (raw * 10f).roundToInt() / 10f
                            onSpeedChange(snapped.coerceIn(0.5f, 2.0f))
                        },
                        valueRange = 0.5f..2.0f,
                        steps = 14,
                        modifier = Modifier.testTag("speed_slider")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.generate_spoken_style),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = if (spokenStyle) "பேச்சுத் தமிழ் + எண்கள் & இயல்பான நிறுத்தம்"
                                else "கொடுத்த எழுத்துத் தமிழ் அப்படியே பேசும்",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = spokenStyle,
                            onCheckedChange = onSpokenStyleChange,
                            modifier = Modifier.testTag("spoken_style_switch")
                        )
                    }
                }
            }
        }

        item {
            AnimatedVisibility(visible = isBusy || playbackState.phase == PlaybackPhase.COMPLETED) {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (playbackState.phase == PlaybackPhase.COMPLETED) SuccessGreen.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val khzText = remember(playbackState.sampleRate) {
                                String.format(Locale.US, "%.1f kHz", playbackState.sampleRate / 1000.0)
                            }
                            Text(
                                text = when (playbackState.phase) {
                                    PlaybackPhase.SYNTHESIZING_AND_PLAYING -> "உருவாக்கி இயக்கப்படுகிறது ($khzText)"
                                    PlaybackPhase.PLAYING_CACHED -> "மீண்டும் இயக்கப்படுகிறது ($khzText)"
                                    PlaybackPhase.PAUSED -> "இடைநிறுத்தப்பட்டது"
                                    PlaybackPhase.COMPLETED -> "நிறைவடைந்தது · ${String.format(Locale.US, "%.1f", playbackState.durationMs / 1000.0)} வி"
                                    else -> ""
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = if (playbackState.phase == PlaybackPhase.COMPLETED) SuccessGreen else MaterialTheme.colorScheme.primary
                            )
                            if (playbackState.totalSentences > 0) {
                                Text(
                                    text = "${playbackState.currentSentenceIndex} / ${playbackState.totalSentences}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontFamily = StudioNumericFontFamily
                                )
                            }
                        }

                        if (playbackState.totalSentences > 0) {
                            LinearProgressIndicator(
                                progress = { playbackState.progressFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                        }

                        if (playbackState.currentSentenceText.isNotBlank() && isBusy) {
                            Text(
                                text = playbackState.currentSentenceText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (playbackState.phase == PlaybackPhase.ERROR && playbackState.errorMessageTa != null) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = playbackState.errorMessageTa,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (playbackState.phase == PlaybackPhase.SYNTHESIZING_AND_PLAYING) {
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("cancel_synthesis_btn")
                    ) {
                        Icon(Icons.Filled.Cancel, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.generate_cancel), style = MaterialTheme.typography.titleMedium)
                    }
                } else {
                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                pendingGenerate = true
                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                onGenerate(text)
                            }
                        },
                        enabled = text.isNotBlank() && activePackId != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("generate_btn")
                    ) {
                        Icon(Icons.Filled.GraphicEq, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.generate_btn), style = MaterialTheme.typography.titleMedium)
                    }
                }

                // Playback controls row (Play / Pause / Stop)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onPlay,
                        enabled = playbackState.phase == PlaybackPhase.PAUSED ||
                            (playbackState.phase == PlaybackPhase.COMPLETED && hasWavOutput),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("play_btn")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.generate_play),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = onPause,
                        enabled = playbackState.phase == PlaybackPhase.SYNTHESIZING_AND_PLAYING ||
                            playbackState.phase == PlaybackPhase.PLAYING_CACHED,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1.2f)
                            .height(48.dp)
                            .testTag("pause_btn")
                    ) {
                        Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.generate_pause),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = onStop,
                        enabled = isBusy,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("stop_btn")
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.generate_stop),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Save WAV & Share row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            saveWavLauncher.launch("tamil_voice_${System.currentTimeMillis()}.wav")
                        },
                        enabled = hasWavOutput,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("save_wav_btn")
                    ) {
                        Icon(Icons.Filled.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.generate_save_wav))
                    }
                    OutlinedButton(
                        onClick = {
                            val shareIntent = onBuildShareIntent()
                            if (shareIntent != null) {
                                context.startActivity(Intent.createChooser(shareIntent, "தமிழ் WAV பகிர்"))
                            }
                        },
                        enabled = hasWavOutput,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("share_wav_btn")
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.generate_share))
                    }
                }
            }
        }
    }
}
