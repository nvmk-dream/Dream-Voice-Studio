package com.example.ui.screens

import android.net.Uri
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.VoiceProfile
import com.example.ui.AudioImportUiState
import com.example.ui.theme.StudioNumericFontFamily
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VoicesScreen(
    profiles: List<VoiceProfile>,
    previewingProfileId: Long?,
    audioImportState: AudioImportUiState,
    onRecordNewClick: () -> Unit,
    onTogglePreview: (VoiceProfile) -> Unit,
    onRenameProfile: (Long, String) -> Unit,
    onDeleteProfile: (VoiceProfile) -> Unit,
    onExportZip: (VoiceProfile, Uri) -> Unit,
    onImportZip: (Uri) -> Unit,
    onImportAudioFile: (Uri) -> Unit,
    onConfirmSaveImportedAudio: (String, String) -> Unit,
    onDismissAudioImport: () -> Unit
) {
    var profilePendingRename by remember { mutableStateOf<VoiceProfile?>(null) }
    var profilePendingDelete by remember { mutableStateOf<VoiceProfile?>(null) }
    var profilePendingExport by remember { mutableStateOf<VoiceProfile?>(null) }

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportZip(uri)
    }

    val importAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportAudioFile(uri)
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val target = profilePendingExport
        profilePendingExport = null
        if (uri != null && target != null) {
            onExportZip(target, uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onRecordNewClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("record_new_voice_btn")
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.voices_record_new))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            importAudioLauncher.launch(
                                arrayOf("audio/*", "application/ogg", "application/octet-stream")
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("import_voice_audio_btn")
                    ) {
                        Icon(Icons.Filled.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.voices_import_audio))
                    }
                    OutlinedButton(
                        onClick = { importZipLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("import_voice_zip_btn")
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.voices_import_zip))
                    }
                }
            }
        }

        if (profiles.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(64.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier
                                    .padding(16.dp)
                                    .fillMaxSize()
                            )
                        }
                        Text(
                            text = stringResource(R.string.voices_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(R.string.voices_empty_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(profiles, key = { it.id }) { profile ->
                val isPlaying = previewingProfileId == profile.id
                val wavExists = remember(profile.wavPath) { File(profile.wavPath).exists() }
                val dateText = remember(profile.createdAt) {
                    SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(profile.createdAt))
                }

                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.name,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "${profile.lang.uppercase()} · $dateText",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = StudioNumericFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { onTogglePreview(profile) },
                                enabled = wavExists,
                                modifier = Modifier.testTag("preview_voice_${profile.id}")
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                    contentDescription = if (isPlaying) "நிறுத்து" else "கேள்",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = "“${profile.transcript}”",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { profilePendingRename = profile },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("rename_voice_${profile.id}")
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.voices_rename))
                            }
                            OutlinedButton(
                                onClick = {
                                    profilePendingExport = profile
                                    exportZipLauncher.launch("${profile.name.replace(" ", "_")}.zip")
                                },
                                enabled = wavExists,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("export_voice_${profile.id}")
                            ) {
                                Icon(Icons.Filled.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.voices_export_zip))
                            }
                            IconButton(
                                onClick = { profilePendingDelete = profile },
                                modifier = Modifier.testTag("delete_voice_${profile.id}")
                            ) {
                                Icon(
                                    Icons.Filled.DeleteOutline,
                                    contentDescription = stringResource(R.string.voices_delete),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    profilePendingRename?.let { target ->
        var newName by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { profilePendingRename = null },
            title = { Text(stringResource(R.string.voices_rename)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.sample_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameProfile(target.id, newName)
                        profilePendingRename = null
                    },
                    enabled = newName.isNotBlank()
                ) {
                    Text("சேமி")
                }
            },
            dismissButton = {
                TextButton(onClick = { profilePendingRename = null }) {
                    Text("ரத்து")
                }
            }
        )
    }

    profilePendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { profilePendingDelete = null },
            title = { Text("சுயவிவரத்தை நீக்கவா?") },
            text = { Text("'${target.name}' மற்றும் அதன் WAV கோப்பு நிரந்தரமாக நீக்கப்படும்.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteProfile(target)
                        profilePendingDelete = null
                    }
                ) {
                    Text(stringResource(R.string.voices_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { profilePendingDelete = null }) {
                    Text("ரத்து")
                }
            }
        )
    }

    when (audioImportState) {
        AudioImportUiState.Idle -> Unit
        AudioImportUiState.Decoding -> {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.import_audio_dialog_title)) },
                text = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        Text(
                            text = stringResource(R.string.import_audio_decoding),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                },
                confirmButton = {}
            )
        }
        is AudioImportUiState.ReadyForDetails -> {
            val sample = audioImportState.sample
            var profileName by remember(sample) { mutableStateOf(sample.suggestedName) }
            var transcript by remember(sample) { mutableStateOf("") }
            val durationSecText = remember(sample.durationMs) {
                String.format(Locale.US, "%.1f வி · 24 kHz Mono WAV", sample.durationMs / 1000.0)
            }

            AlertDialog(
                onDismissRequest = onDismissAudioImport,
                title = { Text(stringResource(R.string.import_audio_dialog_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = durationSecText,
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = StudioNumericFontFamily,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        OutlinedTextField(
                            value = profileName,
                            onValueChange = { profileName = it },
                            label = { Text(stringResource(R.string.sample_name_label)) },
                            placeholder = { Text(stringResource(R.string.sample_name_hint)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("import_audio_name_input")
                        )
                        OutlinedTextField(
                            value = transcript,
                            onValueChange = { transcript = it },
                            label = { Text(stringResource(R.string.sample_transcript_label)) },
                            placeholder = { Text(stringResource(R.string.sample_transcript_hint)) },
                            minLines = 2,
                            isError = transcript.isBlank(),
                            supportingText = {
                                Text("ஆடியோவில் உள்ள சரியான தமிழ் வாக்கியத்தை உள்ளிடவும்.")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("import_audio_transcript_input")
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { onConfirmSaveImportedAudio(profileName, transcript) },
                        enabled = profileName.isNotBlank() && transcript.isNotBlank(),
                        modifier = Modifier.testTag("import_audio_save_btn")
                    ) {
                        Text(stringResource(R.string.sample_save))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = onDismissAudioImport,
                        modifier = Modifier.testTag("import_audio_cancel_btn")
                    ) {
                        Text("ரத்து")
                    }
                }
            )
        }
    }
}
