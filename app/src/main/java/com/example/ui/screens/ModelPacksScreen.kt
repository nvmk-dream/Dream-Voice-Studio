package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.tts.ModelPackUiItem
import com.example.ui.components.ModelPackCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPacksScreen(
    packs: List<ModelPackUiItem>,
    activePackId: String?,
    onSelectPack: (String) -> Unit,
    onDownloadOrResume: (String) -> Unit,
    onPause: (String) -> Unit,
    onRedownload: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAddCustomZipUrl: (String, String, String?) -> Unit,
    onImportLocalZip: (Uri, String) -> Unit,
    onNavigateBack: () -> Unit
) {
    var showCustomDialog by remember { mutableStateOf(false) }

    val zipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportLocalZip(uri, "இறக்குமதி செய்யப்பட்ட தமிழ் குரல்")
        }
    }

    BackHandler(onBack = onNavigateBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pack_manager_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("model_packs_back_btn")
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(packs, key = { it.definition.id }) { item ->
                ModelPackCard(
                    item = item,
                    isActive = item.definition.id == activePackId,
                    onDownloadOrResume = { onDownloadOrResume(item.definition.id) },
                    onPause = { onPause(item.definition.id) },
                    onRedownload = { onRedownload(item.definition.id) },
                    onDelete = { onDelete(item.definition.id) },
                    onSelect = { onSelectPack(item.definition.id) }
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
                            .testTag("packs_import_zip_btn")
                    ) {
                        Icon(Icons.Filled.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.pack_import_zip))
                    }
                    OutlinedButton(
                        onClick = { showCustomDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("packs_custom_url_btn")
                    ) {
                        Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("ZIP URL")
                    }
                }
            }
        }
    }

    if (showCustomDialog) {
        CustomPackUrlDialog(
            onDismiss = { showCustomDialog = false },
            onConfirm = { title, url, sha ->
                showCustomDialog = false
                onAddCustomZipUrl(title, url, sha)
            }
        )
    }
}
