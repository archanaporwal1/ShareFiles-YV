package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.Brightness7
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.MainViewModel
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.IncomingTransferDialog
import com.example.ui.screens.LegalInfoScreen
import com.example.ui.screens.LegalTopic
import com.example.ui.screens.QrScannerScreen
import com.example.ui.screens.ReceiveScreen
import com.example.ui.screens.SendRadarScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.WelcomeScreen
import com.example.ui.theme.ShareFilesYvTheme
import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute {
    @Serializable data object Send : AppRoute
    @Serializable data object Receive : AppRoute
    @Serializable data object History : AppRoute
    @Serializable data object Settings : AppRoute
    @Serializable data object QrScanner : AppRoute
    @Serializable data class Legal(val topicName: String) : AppRoute
}

private data class NavTabItem(
    val route: AppRoute,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        mainViewModel.handleIncomingShareIntent(intent)
        setContent {
            val prefs by mainViewModel.preferences.collectAsStateWithLifecycle()

            ShareFilesYvTheme(darkTheme = prefs.isDarkMode) {
                ShareFilesRootApp(viewModel = mainViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        mainViewModel.handleIncomingShareIntent(intent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareFilesRootApp(viewModel: MainViewModel) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val localIp by viewModel.localIp.collectAsStateWithLifecycle()
    val serverPort by viewModel.serverPort.collectAsStateWithLifecycle()
    val discoveredPeers by viewModel.discoveredPeers.collectAsStateWithLifecycle()
    val multicastBlockedHint by viewModel.multicastBlockedHint.collectAsStateWithLifecycle()
    val stagedFiles by viewModel.stagedFiles.collectAsStateWithLifecycle()
    val stagedTextSnippet by viewModel.stagedTextSnippet.collectAsStateWithLifecycle()
    val isPreparingFiles by viewModel.isPreparingFiles.collectAsStateWithLifecycle()
    val transferProgress by viewModel.transferProgress.collectAsStateWithLifecycle()
    val incomingRequest by viewModel.incomingRequest.collectAsStateWithLifecycle()
    val activeRoomPin by viewModel.activeRoomPin.collectAsStateWithLifecycle()
    val hotspotInfo by viewModel.hotspotInfo.collectAsStateWithLifecycle()
    val signalingState by viewModel.signalingState.collectAsStateWithLifecycle()
    val webRtcChannelReady by viewModel.webRtcChannelReady.collectAsStateWithLifecycle()
    val webRtcIceState by viewModel.webRtcIceState.collectAsStateWithLifecycle()
    val webRtcRemoteAlias by viewModel.webRtcRemoteAlias.collectAsStateWithLifecycle()
    val historyList by viewModel.historyList.collectAsStateWithLifecycle()
    val trustedDevices by viewModel.trustedDevices.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val routeToSendSignal by viewModel.routeToSendSignal.collectAsStateWithLifecycle()

    var showWelcome by remember { mutableStateOf(routeToSendSignal == 0L) }
    var welcomeLegalTopic by remember { mutableStateOf<LegalTopic?>(null) }

    LaunchedEffect(routeToSendSignal) {
        if (routeToSendSignal > 0L) {
            showWelcome = false
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(showWelcome) {
        if (!showWelcome && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    if (showWelcome) {
        if (welcomeLegalTopic != null) {
            LegalInfoScreen(
                topic = welcomeLegalTopic!!,
                onBack = { welcomeLegalTopic = null }
            )
        } else {
            WelcomeScreen(
                deviceAlias = prefs.deviceAlias,
                onContinue = {
                    viewModel.completeWelcome()
                    showWelcome = false
                },
                onOpenPrivacy = { welcomeLegalTopic = LegalTopic.PRIVACY },
                onOpenTerms = { welcomeLegalTopic = LegalTopic.TERMS }
            )
        }
        return
    }

    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(routeToSendSignal) {
        if (routeToSendSignal > 0L) {
            navController.navigate(AppRoute.Send) {
                popUpTo(AppRoute.Send) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(statusBanner) {
        statusBanner?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    val navTabs = remember {
        listOf(
            NavTabItem(AppRoute.Send, "Send", Icons.Rounded.Radar, Icons.Outlined.Radar, "nav_send"),
            NavTabItem(AppRoute.Receive, "Receive", Icons.Rounded.Download, Icons.Outlined.Download, "nav_receive"),
            NavTabItem(AppRoute.History, "History", Icons.Rounded.History, Icons.Outlined.History, "nav_history"),
            NavTabItem(AppRoute.Settings, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings")
        )
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRouteName = backStackEntry?.destination?.route.orEmpty()
    val isFullScreenSubRoute = currentRouteName.contains("QrScanner") || currentRouteName.contains("Legal")

    incomingRequest?.let { req ->
        IncomingTransferDialog(
            request = req,
            onRespond = { accept, trust -> viewModel.respondToIncomingRequest(accept, trust) }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 680.dp

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (!isFullScreenSubRoute) {
                    TopAppBar(
                        title = { Text("ShareFiles-YV") },
                        navigationIcon = {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_sharefiles_yv_fg),
                                contentDescription = "ShareFiles-YV",
                                tint = androidx.compose.ui.graphics.Color.Unspecified,
                                modifier = Modifier
                                    .padding(start = 12.dp)
                                    .size(32.dp)
                            )
                        },
                        actions = {
                            IconButton(
                                onClick = { viewModel.toggleDarkMode() },
                                modifier = Modifier.testTag("topbar_theme_toggle")
                            ) {
                                Icon(
                                    imageVector = if (prefs.isDarkMode) Icons.Rounded.Brightness7 else Icons.Rounded.Brightness4,
                                    contentDescription = if (prefs.isDarkMode) "Switch to Light Mode" else "Switch to Dark Mode"
                                )
                            }
                        }
                    )
                }
            },
            bottomBar = {
                if (!useNavRail && !isFullScreenSubRoute) {
                    NavigationBar {
                        navTabs.forEach { tab ->
                            val selected = currentRouteName.contains(tab.route::class.simpleName ?: "")
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(AppRoute.Send) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail && !isFullScreenSubRoute) {
                    NavigationRail {
                        navTabs.forEach { tab ->
                            val selected = currentRouteName.contains(tab.route::class.simpleName ?: "")
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(AppRoute.Send) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = AppRoute.Send,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<AppRoute.Send> {
                        SendRadarScreen(
                            deviceAlias = prefs.deviceAlias,
                            localIp = localIp,
                            serverPort = serverPort,
                            discoveredPeers = discoveredPeers,
                            multicastBlockedHint = multicastBlockedHint,
                            stagedFiles = stagedFiles,
                            stagedTextSnippet = stagedTextSnippet,
                            isPreparingFiles = isPreparingFiles,
                            transferProgress = transferProgress,
                            webRtcChannelReady = webRtcChannelReady,
                            webRtcRemoteAlias = webRtcRemoteAlias,
                            onAddMediaUris = viewModel::addUrisToStage,
                            onAddDocumentUris = viewModel::addUrisToStage,
                            onAddFolderUri = viewModel::addFolderTreeToStage,
                            onRemoveStagedFile = viewModel::removeStagedFile,
                            onSetTextSnippet = viewModel::setStagedTextSnippet,
                            onClearStaged = viewModel::clearStagedItems,
                            onSendToLanPeer = viewModel::sendToLanPeer,
                            onSendOverWebRtc = viewModel::sendOverWebRtc,
                            onRefreshRadar = viewModel::refreshNetwork,
                            onOpenQrScanner = { navController.navigate(AppRoute.QrScanner) },
                            onConnectPinRoom = viewModel::connectEnterpriseWebRtcRoom,
                            onProbeManualIp = viewModel::probeAndAddManualPeer,
                            onDismissProgress = viewModel::dismissTransferProgress
                        )
                    }

                    composable<AppRoute.Receive> {
                        ReceiveScreen(
                            deviceAlias = prefs.deviceAlias,
                            fingerprint = prefs.fingerprintSha256,
                            localIp = localIp,
                            serverPort = serverPort,
                            activeRoomPin = activeRoomPin,
                            hotspotInfo = hotspotInfo,
                            signalingState = signalingState,
                            webRtcIceState = webRtcIceState,
                            webRtcChannelReady = webRtcChannelReady,
                            transferProgress = transferProgress,
                            lanQrJson = viewModel.buildLanQrJson(),
                            relayQrJson = viewModel.buildRelayQrJson(),
                            onStartHotspot = viewModel::startLocalHotspot,
                            onStopHotspot = viewModel::stopLocalHotspot,
                            onStartWebRtcRoom = viewModel::connectEnterpriseWebRtcRoom,
                            onDisconnectWebRtc = viewModel::disconnectWebRtcRoom,
                            onRegeneratePin = viewModel::regenerateRoomPin,
                            onDismissProgress = viewModel::dismissTransferProgress
                        )
                    }

                    composable<AppRoute.History> {
                        HistoryScreen(
                            items = historyList,
                            onOpenFile = viewModel::openContentUri,
                            onShareFile = viewModel::shareContentUri,
                            onDeleteItem = viewModel::deleteHistoryItem,
                            onClearAll = viewModel::clearHistory
                        )
                    }

                    composable<AppRoute.Settings> {
                        SettingsScreen(
                            preferences = prefs,
                            trustedDevices = trustedDevices,
                            onToggleDarkMode = viewModel::setDarkMode,
                            onUpdateAlias = viewModel::updateDeviceAlias,
                            onToggleAutoAccept = viewModel::setAutoAcceptTrusted,
                            onUpdateSignalingUrl = viewModel::updateSignalingServerUrl,
                            onUntrustDevice = viewModel::untrustDevice,
                            onOpenLegal = { topic ->
                                navController.navigate(AppRoute.Legal(topic.name))
                            }
                        )
                    }

                    composable<AppRoute.QrScanner> {
                        QrScannerScreen(
                            onQrDecoded = { text ->
                                viewModel.handleScannedQr(text)
                                navController.popBackStack()
                            },
                            onManualInputSubmitted = { text ->
                                viewModel.handleScannedQr(text)
                                navController.popBackStack()
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<AppRoute.Legal> { entry ->
                        val topicName = entry.arguments?.getString("topicName") ?: LegalTopic.PRIVACY.name
                        val topic = runCatching { LegalTopic.valueOf(topicName) }.getOrDefault(LegalTopic.PRIVACY)
                        LegalInfoScreen(
                            topic = topic,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
