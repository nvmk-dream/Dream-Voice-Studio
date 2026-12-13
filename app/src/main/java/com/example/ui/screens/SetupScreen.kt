package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.tts.ModelPackUiItem
import com.example.ui.components.ModelPackCard

@Composable
fun SetupScreen(
    packs: List<ModelPackUiItem>,
    hasInstalledPack: Boolean,
    onDownloadOrResume: (String) -> Unit,
    onPause: (String) -> Unit,
    onRedownload: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAddCustomZipUrl: (String, String, String?) -> Unit,
    onImportLocalZip: (Uri, String) -> Unit,
    onContinueToStudio: () -> Unit
) {
    var showCustomUrlDialog by remember { mutableStateOf(false) }

    val zipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportLocalZip(uri, "இறக்குமதி செய்யப்பட்ட தமிழ் குரல்")
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(MaterialTheme.shapes.extraLarge)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_studio_hero_1797145833651),
                        contentDescription = "குரல் ஸ்டுடியோ ஒலி அலைகள்",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color(0x330A0F1F),
                                        Color(0xEE0A0F1F)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Lock,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = stringResource(R.string.setup_offline_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.setup_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White
                        )
                        Text(
                            text = stringResource(R.string.setup_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD6DCEB)
                        )
                    }
                }
            }

            items(packs, key = { it.definition.id }) { item ->
                ModelPackCard(
                    item = item,
                    isActive = false,
                    onDownloadOrResume = { onDownloadOrResume(item.definition.id) },
                    onPause = { onPause(item.definition.id) },
                    onRedownload = { onRedownload(item.definition.id) },
                    onDelete = { onDelete(item.definition.id) }
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { zipPicker.launch(arrayOf("application/zip", "application/octet-stream")) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("setup_import_zip_btn")
                    ) {
                        Icon(Icons.Filled.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.pack_import_zip))
                    }
                    OutlinedButton(
                        onClick = { showCustomUrlDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("setup_custom_url_btn")
                    ) {
                        Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("ZIP URL")
                    }
                }
            }

            item {
                Button(
                    onClick = onContinueToStudio,
                    enabled = hasInstalledPack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("setup_continue_btn")
                ) {
                    Text(
                        text = if (hasInstalledPack) {
                            stringResource(R.string.setup_continue)
                        } else {
                            "தொடர குறைந்தபட்சம் 1 தொகுப்பை நிறுவவும்"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (hasInstalledPack) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    }
                }
            }
        }
    }

    if (showCustomUrlDialog) {
        CustomPackUrlDialog(
            onDismiss = { showCustomUrlDialog = false },
            onConfirm = { title, url, sha ->
                showCustomUrlDialog = false
                onAddCustomZipUrl(title, url, sha)
            }
        )
    }
}

@Composable
fun CustomPackUrlDialog(
    onDismiss: () -> Unit,
    onConfirm: (titleTa: String, url: String, sha256: String?) -> Unit
) {
    var title by remember { mutableStateOf("தனிப்பயன் தமிழ் குரல்") }
    var url by remember { mutableStateOf("") }
    var sha256 by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pack_custom_url_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("குரல் பெயர்") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.pack_custom_url_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_pack_url_input")
                )
                OutlinedTextField(
                    value = sha256,
                    onValueChange = { sha256 = it },
                    label = { Text(stringResource(R.string.pack_custom_sha_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title, url, sha256.takeIf { it.isNotBlank() }) },
                enabled = url.isNotBlank(),
                modifier = Modifier.testTag("custom_pack_confirm_btn")
            ) {
                Text(stringResource(R.string.pack_add_download))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("ரத்து")
            }
        }
    )
}
