package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.StudioViewModel
import com.example.ui.navigation.StudioRoute
import com.example.ui.screens.CreditsScreen
import com.example.ui.screens.GenerateScreen
import com.example.ui.screens.ModelPacksScreen
import com.example.ui.screens.RecordSampleScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SetupScreen
import com.example.ui.screens.VoicesScreen
import com.example.ui.theme.DreamVoiceTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DreamVoiceTheme(darkTheme = true, dynamicColor = false) {
                DreamVoiceApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DreamVoiceApp(viewModel: StudioViewModel = viewModel()) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val packs by viewModel.packs.collectAsStateWithLifecycle()
    val installedPacks by viewModel.installedPacks.collectAsStateWithLifecycle()
    val hasInstalledPack by viewModel.hasInstalledPack.collectAsStateWithLifecycle()
    val activePackId by viewModel.activePackId.collectAsStateWithLifecycle()
    val speed by viewModel.speed.collectAsStateWithLifecycle()
    val spokenStyle by viewModel.spokenStyle.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val voiceProfiles by viewModel.voiceProfiles.collectAsStateWithLifecycle()
    val recordingState by viewModel.recordingState.collectAsStateWithLifecycle()
    val memorySnapshot by viewModel.memorySnapshot.collectAsStateWithLifecycle()
    val uiMessage by viewModel.uiMessage.collectAsStateWithLifecycle()
    val previewingProfileId by viewModel.previewingProfileId.collectAsStateWithLifecycle()
    val audioImportState by viewModel.audioImportState.collectAsStateWithLifecycle()
    val selectedProfileId by viewModel.selectedProfileId.collectAsStateWithLifecycle()

    LaunchedEffect(uiMessage) {
        val msg = uiMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = navBackStackEntry?.destination

    // Block on Setup screen whenever no pack is installed
    LaunchedEffect(hasInstalledPack, currentDest) {
        if (!hasInstalledPack && currentDest != null && !currentDest.hasRoute<StudioRoute.Setup>()) {
            navController.navigate(StudioRoute.Setup) {
                popUpTo(0) { inclusive = true }
            }
        }
    }

    val showMainChrome = currentDest?.let {
        it.hasRoute<StudioRoute.Generate>() ||
            it.hasRoute<StudioRoute.Voices>() ||
            it.hasRoute<StudioRoute.Settings>()
    } == true

    val startDest: StudioRoute = remember {
        if (hasInstalledPack) StudioRoute.Generate else StudioRoute.Setup
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (showMainChrome) {
                val title = when {
                    currentDest?.hasRoute<StudioRoute.Generate>() == true -> stringResource(R.string.generate_title)
                    currentDest?.hasRoute<StudioRoute.Voices>() == true -> stringResource(R.string.voices_title)
                    currentDest?.hasRoute<StudioRoute.Settings>() == true -> stringResource(R.string.settings_title)
                    else -> stringResource(R.string.app_name)
                }
                TopAppBar(
                    title = { Text(title) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        },
        bottomBar = {
            if (showMainChrome) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    val isGenerate = currentDest?.hasRoute<StudioRoute.Generate>() == true
                    val isVoices = currentDest?.hasRoute<StudioRoute.Voices>() == true
                    val isSettings = currentDest?.hasRoute<StudioRoute.Settings>() == true

                    NavigationBarItem(
                        selected = isGenerate,
                        onClick = {
                            navController.navigate(StudioRoute.Generate) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                if (isGenerate) Icons.Filled.GraphicEq else Icons.Outlined.GraphicEq,
                                contentDescription = stringResource(R.string.nav_generate)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_generate)) },
                        modifier = Modifier.testTag("nav_generate")
                    )

                    NavigationBarItem(
                        selected = isVoices,
                        onClick = {
                            navController.navigate(StudioRoute.Voices) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                if (isVoices) Icons.Filled.Mic else Icons.Outlined.Mic,
                                contentDescription = stringResource(R.string.nav_voices)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_voices)) },
                        modifier = Modifier.testTag("nav_voices")
                    )

                    NavigationBarItem(
                        selected = isSettings,
                        onClick = {
                            navController.navigate(StudioRoute.Settings) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                if (isSettings) Icons.Filled.Settings else Icons.Outlined.Settings,
                                contentDescription = stringResource(R.string.nav_settings)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_settings)) },
                        modifier = Modifier.testTag("nav_settings")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            NavHost(
                navController = navController,
                startDestination = startDest
            ) {
                composable<StudioRoute.Setup> {
                    SetupScreen(
                        packs = packs,
                        hasInstalledPack = hasInstalledPack,
                        onDownloadOrResume = viewModel::startOrResumeDownload,
                        onPause = viewModel::pauseDownload,
                        onRedownload = viewModel::redownloadPack,
                        onDelete = viewModel::deletePack,
                        onAddCustomZipUrl = viewModel::addCustomZipPack,
                        onImportLocalZip = viewModel::importLocalPackZip,
                        onContinueToStudio = {
                            navController.navigate(StudioRoute.Generate) {
                                popUpTo(StudioRoute.Setup) { inclusive = true }
                            }
                        }
                    )
                }

                composable<StudioRoute.Generate> {
                    GenerateScreen(
                        installedPacks = installedPacks,
                        activePackId = activePackId,
                        voiceProfiles = voiceProfiles,
                        selectedProfileId = selectedProfileId,
                        speed = speed,
                        spokenStyle = spokenStyle,
                        playbackState = playbackState,
                        onSelectPack = viewModel::selectActivePack,
                        onSelectProfile = viewModel::selectVoiceProfile,
                        onSpeedChange = viewModel::updateSpeed,
                        onSpokenStyleChange = viewModel::updateSpokenStyle,
                        onGenerate = viewModel::generateAndPlay,
                        onPlay = viewModel::playOrResume,
                        onPause = viewModel::pausePlayback,
                        onStop = viewModel::stopOrCancelPlayback,
                        onSaveWav = viewModel::saveGeneratedWavToUri,
                        onBuildShareIntent = viewModel::buildShareIntent
                    )
                }

                composable<StudioRoute.Voices> {
                    VoicesScreen(
                        profiles = voiceProfiles,
                        selectedProfileId = selectedProfileId,
                        previewingProfileId = previewingProfileId,
                        audioImportState = audioImportState,
                        onRecordNewClick = {
                            navController.navigate(StudioRoute.RecordSample)
                        },
                        onSelectProfile = viewModel::selectVoiceProfile,
                        onTogglePreview = viewModel::togglePreviewProfile,
                        onRenameProfile = viewModel::renameProfile,
                        onDeleteProfile = viewModel::deleteProfile,
                        onExportZip = viewModel::exportProfileZip,
                        onImportZip = viewModel::importProfileZip,
                        onImportAudioFile = viewModel::importAudioForProfileDialog,
                        onReimportProfileAudio = viewModel::reimportAudioForProfile,
                        onConfirmSaveImportedAudio = viewModel::confirmSaveImportedAudio,
                        onDismissAudioImport = viewModel::dismissAudioImportDialog
                    )
                }

                composable<StudioRoute.RecordSample> {
                    RecordSampleScreen(
                        recordingState = recordingState,
                        onStartRecording = viewModel::startSampleRecording,
                        onStopRecording = viewModel::stopSampleRecording,
                        onResetRecording = viewModel::resetSampleRecording,
                        onImportAudioFile = viewModel::importAudioIntoRecorder,
                        onSaveProfile = viewModel::saveVoiceProfile,
                        onNavigateBack = { navController.popBackStack() }
                    )
                }

                composable<StudioRoute.Settings> {
                    SettingsScreen(
                        memorySnapshot = memorySnapshot,
                        installedCount = installedPacks.size,
                        profileCount = voiceProfiles.size,
                        onRefreshMemory = viewModel::refreshMemorySnapshot,
                        onReleaseEngine = viewModel::releaseTtsEngine,
                        onOpenModelPacks = { navController.navigate(StudioRoute.ModelPacks) },
                        onOpenVoices = {
                            navController.navigate(StudioRoute.Voices) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onOpenCredits = { navController.navigate(StudioRoute.Credits) }
                    )
                }

                composable<StudioRoute.ModelPacks> {
                    ModelPacksScreen(
                        packs = packs,
                        activePackId = activePackId,
                        onSelectPack = viewModel::selectActivePack,
                        onDownloadOrResume = viewModel::startOrResumeDownload,
                        onPause = viewModel::pauseDownload,
                        onRedownload = viewModel::redownloadPack,
                        onDelete = viewModel::deletePack,
                        onAddCustomZipUrl = viewModel::addCustomZipPack,
                        onImportLocalZip = viewModel::importLocalPackZip,
                        onNavigateBack = { navController.popBackStack() }
                    )
                }

                composable<StudioRoute.Credits> {
                    CreditsScreen(
                        onNavigateBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
