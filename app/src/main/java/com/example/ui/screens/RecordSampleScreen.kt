package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.audio.RecordingState
import com.example.audio.SpeakerEmbedder
import com.example.audio.WavAudioUtil
import com.example.ui.components.LiveWaveformBars
import com.example.ui.theme.StudioNumericFontFamily
import com.example.ui.theme.SuccessGreen
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordSampleScreen(
    recordingState: RecordingState,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onResetRecording: () -> Unit,
    onImportAudioFile: (Uri, (String) -> Unit) -> Unit,
    onSaveProfile: (name: String, transcript: String, onSaved: () -> Unit) -> Unit,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            onStartRecording()
        }
    }

    var profileName by rememberSaveable { mutableStateOf("") }
    var transcript by rememberSaveable { mutableStateOf("") }

    val importSampleAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportAudioFile(uri) { suggested ->
                if (profileName.isBlank()) {
                    profileName = suggested
                }
            }
        }
    }

    BackHandler {
        onResetRecording()
        onNavigateBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            onResetRecording()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.sample_screen_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            onResetRecording()
                            onNavigateBack()
                        },
                        modifier = Modifier.testTag("record_back_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "பின்செல்")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!hasMicPermission) {
                item {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.sample_permission_needed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Button(
                                onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                modifier = Modifier.testTag("grant_mic_permission_btn")
                            ) {
                                Text(stringResource(R.string.sample_grant_permission))
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "24 kHz Mono · பதிவு 3–10 வி / கோப்பு ≤20 வி",
                                style = MaterialTheme.typography.labelLarge,
                                fontFamily = StudioNumericFontFamily,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            val timerSec = when (recordingState) {
                                is RecordingState.Recording -> recordingState.elapsedMs / 1000.0
                                is RecordingState.Ready -> recordingState.durationMs / 1000.0
                                else -> 0.0
                            }
                            val maxSecLabel = if (recordingState is RecordingState.Ready && recordingState.durationMs > 10_000L) {
                                20.0
                            } else {
                                10.0
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%.1f / %.1f வி", timerSec, maxSecLabel),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontFamily = StudioNumericFontFamily,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }

                        val bars = when (recordingState) {
                            is RecordingState.Recording -> recordingState.waveformHistory
                            is RecordingState.Ready -> List(40) { 0.45f }
                            else -> emptyList()
                        }
                        LiveWaveformBars(
                            amplitudes = bars,
                            activeColor = when (recordingState) {
                                is RecordingState.Recording -> MaterialTheme.colorScheme.tertiary
                                is RecordingState.Ready -> SuccessGreen
                                else -> MaterialTheme.colorScheme.primary
                            }
                        )

                        when (recordingState) {
                            RecordingState.Idle -> {
                                Button(
                                    onClick = {
                                        if (hasMicPermission) {
                                            onStartRecording()
                                        } else {
                                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .testTag("start_record_btn")
                                ) {
                                    Icon(Icons.Filled.Mic, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.sample_start_record))
                                }
                                OutlinedButton(
                                    onClick = {
                                        importSampleAudioLauncher.launch(
                                            arrayOf("audio/*", "application/ogg", "application/octet-stream")
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("import_sample_audio_btn")
                                ) {
                                    Icon(Icons.Filled.AudioFile, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.sample_import_audio))
                                }
                                Text(
                                    text = "MP3, WAV, M4A, OGG, FLAC · அதிகபட்சம் 20 வினாடிகள்",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            is RecordingState.Recording -> {
                                val canStop = recordingState.elapsedMs >= 3000L
                                Button(
                                    onClick = onStopRecording,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.tertiary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .testTag("stop_record_btn")
                                ) {
                                    Icon(Icons.Filled.Stop, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (canStop) stringResource(R.string.sample_stop_record)
                                        else stringResource(R.string.sample_min_duration)
                                    )
                                }
                            }

                            RecordingState.Processing -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Text("VAD மௌன நீக்கம் & ஒலி சமநிலை…")
                                }
                            }

                            is RecordingState.Ready -> {
                                val detectedF0 = remember(recordingState.processedPcm) {
                                    SpeakerEmbedder.estimateMedianF0Hz(recordingState.processedPcm, WavAudioUtil.SAMPLE_RATE)
                                }
                                Surface(
                                    color = SuccessGreen.copy(alpha = 0.16f),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = SuccessGreen)
                                        val pitchSuffix = if (detectedF0 > 0f) {
                                            " · சராசரி சுருதி: ${detectedF0.roundToInt()} Hz"
                                        } else {
                                            ""
                                        }
                                        Text(
                                            text = "தயார் · மௌனம் நீக்கப்பட்டு 24 kHz WAV ஆக செயலாக்கப்பட்டது (${String.format(Locale.US, "%.1f", recordingState.durationMs / 1000.0)} வி)$pitchSuffix",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = SuccessGreen
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = onResetRecording,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("rerecord_btn")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("மீண்டும் பதிவு செய்")
                                }
                            }

                            is RecordingState.Error -> {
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
                                        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                        Text(
                                            text = recordingState.messageTa,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                                Button(
                                    onClick = onStartRecording,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("retry_record_btn")
                                ) {
                                    Icon(Icons.Filled.Mic, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("மீண்டும் பதிவு செய்")
                                }
                                OutlinedButton(
                                    onClick = {
                                        importSampleAudioLauncher.launch(
                                            arrayOf("audio/*", "application/ogg", "application/octet-stream")
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("retry_import_sample_audio_btn")
                                ) {
                                    Icon(Icons.Filled.AudioFile, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.sample_import_audio))
                                }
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
                        OutlinedTextField(
                            value = profileName,
                            onValueChange = { profileName = it },
                            label = { Text(stringResource(R.string.sample_name_label)) },
                            placeholder = { Text(stringResource(R.string.sample_name_hint)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_name_input")
                        )

                        OutlinedTextField(
                            value = transcript,
                            onValueChange = { transcript = it },
                            label = { Text(stringResource(R.string.sample_transcript_label)) },
                            placeholder = { Text(stringResource(R.string.sample_transcript_hint)) },
                            minLines = 3,
                            isError = transcript.isBlank(),
                            supportingText = {
                                Text("பதிவின் போது பேசிய சரியான தமிழ் வாக்கியம் கட்டாயம் தேவை.")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_transcript_input")
                        )

                        Button(
                            onClick = {
                                onSaveProfile(profileName, transcript) {
                                    onNavigateBack()
                                }
                            },
                            enabled = recordingState is RecordingState.Ready &&
                                profileName.isNotBlank() &&
                                transcript.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("save_profile_btn")
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.sample_save))
                        }
                    }
                }
            }
        }
    }
}
