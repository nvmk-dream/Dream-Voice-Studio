package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.ui.components.DisclosureBanner
import com.example.ui.theme.StudioNumericFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreditsScreen(
    onNavigateBack: () -> Unit
) {
    BackHandler(onBack = onNavigateBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${stringResource(R.string.settings_about)} & ${stringResource(R.string.settings_licenses)}") },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("credits_back_btn")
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "பதிப்பு ${BuildConfig.VERSION_NAME} · arm64-v8a · 100% ஆஃப்லைன்",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = StudioNumericFontFamily,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "இந்த செயலி VITS நரம்பியல் மாதிரிகளை ONNX Runtime CPU (numThreads = 2) வழியாக முழுமையாக உங்கள் சாதனத்திற்குள்ளேயே இயக்குகிறது. உரை அல்லது குரல் தரவு எந்த வெளிப்புற சர்வருக்கும் அனுப்பப்படுவதில்லை.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                LicenseCard(
                    componentName = "sherpa-onnx",
                    licenseName = "Apache License 2.0",
                    description = "k2-fsa / Next-gen Kaldi ஆஃப்லைன் பேச்சு உருவாக்க (OfflineTts) நூலகம்."
                )
            }

            item {
                LicenseCard(
                    componentName = "Meta MMS-TTS (facebook/mms-tts-tam)",
                    licenseName = "CC-BY-NC 4.0",
                    description = "Massively Multilingual Speech தமிழ் VITS ஒலி மாதிரிகள் (வணிக நோக்கற்ற பயன்பாடு). செயற்கையாக உருவாக்கப்பட்ட பேச்சு என்பதை எப்போதும் தெரிவிக்கவும்."
                )
            }

            item {
                LicenseCard(
                    componentName = "ONNX Runtime",
                    licenseName = "MIT License",
                    description = "சாதனத்தில் வேகமான நரம்பியல் வலையமைப்பு கணக்கீட்டிற்கான இயந்திரம்."
                )
            }
        }
    }
}

@Composable
private fun LicenseCard(
    componentName: String,
    licenseName: String,
    description: String
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(text = componentName, style = MaterialTheme.typography.titleMedium)
            Text(
                text = licenseName,
                style = MaterialTheme.typography.labelMedium,
                fontFamily = StudioNumericFontFamily,
                color = MaterialTheme.colorScheme.secondary
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
