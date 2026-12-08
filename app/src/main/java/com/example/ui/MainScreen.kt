package com.example.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.model.MainUiState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StatusSuccess
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.launch

@Composable
fun MainScreen(
    viewModel: MainViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var showFtpConfigDialog by remember { mutableStateOf(false) }
    var showDriveFolderDialog by remember { mutableStateOf(false) }
    var showAppsScriptGuideDialog by remember { mutableStateOf(false) }
    var showA7IvGuideSheet by remember { mutableStateOf(false) }

    // Runtime notification permission launcher for Android 13+ Foreground Service
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        // Proceed with toggling FTP server regardless of notification grant
        viewModel.toggleFtpServer()
    }

    // Google Identity Services OAuth2 Consent launcher
    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { activityResult ->
        viewModel.onGoogleConsentResult(activityResult.data)
    }

    // Zero-permission Android Photo Picker for quick pipeline testing
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        uri?.let { viewModel.enqueueTestPhotoFromUri(it) }
    }

    LaunchedEffect(Unit) {
        viewModel.driveConsentIntent.collect { pendingIntent ->
            val request = IntentSenderRequest.Builder(pendingIntent.intentSender).build()
            driveConsentLauncher.launch(request)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toastMessage.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val handleToggleFtpServer: () -> Unit = {
        if (!uiState.ftpState.isRunning &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.toggleFtpServer()
        }
    }

    val copyToClipboard: (label: String, text: String, toast: String) -> Unit = { label, text, toast ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        scope.launch { snackbarHostState.showSnackbar(toast) }
    }

    val handleCopyCredentials: () -> Unit = {
        val summary = buildString {
            appendLine("Sony A7 IV FTP Settings")
            appendLine("Host: ${uiState.networkStatus.ipAddress}")
            appendLine("Port: ${uiState.ftpConfig.port}")
            appendLine("User: ${uiState.ftpConfig.username}")
            append("Pass: ${uiState.ftpConfig.password}")
        }
        copyToClipboard("Sony FTP Settings", summary, "Đã sao chép thông số FTP vào khay nhớ tạm")
    }

    val handleCopySha1Info: (String, String) -> Unit = { pkg, sha1 ->
        copyToClipboard(
            "Android OAuth SHA-1",
            "Package: $pkg\nSHA-1: $sha1",
            "Đã sao chép Package Name & SHA-1",
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val isExpandedLayout = maxWidth >= 840.dp

            if (isExpandedLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        item {
                            StudioHeroHeader(
                                uiState = uiState,
                                onOpenGuide = { showA7IvGuideSheet = true },
                            )
                        }
                        item {
                            FtpServerCard(
                                ftpConfig = uiState.ftpConfig,
                                ftpState = uiState.ftpState,
                                networkStatus = uiState.networkStatus,
                                onToggleServer = handleToggleFtpServer,
                                onOpenHotspotSettings = viewModel::openHotspotSettings,
                                onRefreshNetwork = viewModel::refreshNetworkStatus,
                                onEditConfig = { showFtpConfigDialog = true },
                                onCopyCredentials = handleCopyCredentials,
                            )
                        }
                        item {
                            GoogleDriveCard(
                                driveState = uiState.driveState,
                                onSelectMode = viewModel::setDriveUploadMode,
                                onSignIn = viewModel::signInGoogleDrive,
                                onSignOut = viewModel::signOutGoogleDrive,
                                onOpenFolderPicker = {
                                    viewModel.refreshDriveFolders()
                                    showDriveFolderDialog = true
                                },
                                onSaveAppsScriptConfig = viewModel::saveAppsScriptConfig,
                                onOpenAppsScriptGuide = { showAppsScriptGuideDialog = true },
                                onCopySha1Info = handleCopySha1Info,
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        item {
                            RetouchConfigCard(
                                settings = uiState.retouchSettings,
                                onSkinSmoothingChange = viewModel::updateSkinSmoothing,
                                onAutoWhiteBalanceToggle = viewModel::toggleAutoWhiteBalance,
                                onBlemishRemovalToggle = viewModel::toggleBlemishRemoval,
                                onDelaySecondsChange = viewModel::updateDelaySeconds,
                            )
                        }
                        item {
                            LiveQueueAndLogsCard(
                                queueItems = uiState.queueItems,
                                logs = uiState.logs,
                                completedCount = uiState.completedCount,
                                onPickTestPhoto = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                    )
                                },
                                onSkipCountdown = viewModel::skipActiveCountdown,
                                onRetryItem = viewModel::retryFailedItem,
                                onClearCompleted = viewModel::clearCompletedItems,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item {
                        StudioHeroHeader(
                            uiState = uiState,
                            onOpenGuide = { showA7IvGuideSheet = true },
                        )
                    }
                    item {
                        FtpServerCard(
                            ftpConfig = uiState.ftpConfig,
                            ftpState = uiState.ftpState,
                            networkStatus = uiState.networkStatus,
                            onToggleServer = handleToggleFtpServer,
                            onOpenHotspotSettings = viewModel::openHotspotSettings,
                            onRefreshNetwork = viewModel::refreshNetworkStatus,
                            onEditConfig = { showFtpConfigDialog = true },
                            onCopyCredentials = handleCopyCredentials,
                        )
                    }
                    item {
                        GoogleDriveCard(
                            driveState = uiState.driveState,
                            onSelectMode = viewModel::setDriveUploadMode,
                            onSignIn = viewModel::signInGoogleDrive,
                            onSignOut = viewModel::signOutGoogleDrive,
                            onOpenFolderPicker = {
                                viewModel.refreshDriveFolders()
                                showDriveFolderDialog = true
                            },
                            onSaveAppsScriptConfig = viewModel::saveAppsScriptConfig,
                            onOpenAppsScriptGuide = { showAppsScriptGuideDialog = true },
                            onCopySha1Info = handleCopySha1Info,
                        )
                    }
                    item {
                        RetouchConfigCard(
                            settings = uiState.retouchSettings,
                            onSkinSmoothingChange = viewModel::updateSkinSmoothing,
                            onAutoWhiteBalanceToggle = viewModel::toggleAutoWhiteBalance,
                            onBlemishRemovalToggle = viewModel::toggleBlemishRemoval,
                            onDelaySecondsChange = viewModel::updateDelaySeconds,
                        )
                    }
                    item {
                        LiveQueueAndLogsCard(
                            queueItems = uiState.queueItems,
                            logs = uiState.logs,
                            completedCount = uiState.completedCount,
                            onPickTestPhoto = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            onSkipCountdown = viewModel::skipActiveCountdown,
                            onRetryItem = viewModel::retryFailedItem,
                            onClearCompleted = viewModel::clearCompletedItems,
                        )
                    }
                }
            }
        }
    }

    if (showFtpConfigDialog) {
        FtpCredentialsDialog(
            initialConfig = uiState.ftpConfig,
            onDismiss = { showFtpConfigDialog = false },
            onSave = viewModel::updateFtpConfig,
        )
    }

    if (showDriveFolderDialog) {
        DriveFolderPickerDialog(
            driveState = uiState.driveState,
            onDismiss = { showDriveFolderDialog = false },
            onRefresh = viewModel::refreshDriveFolders,
            onSelectFolder = viewModel::selectDriveFolder,
            onCreateFolder = viewModel::createAndSelectDriveFolder,
            onApplyFolderLink = viewModel::applySharedFolderLink,
        )
    }

    if (showAppsScriptGuideDialog) {
        AppsScriptGuideDialog(
            onDismiss = { showAppsScriptGuideDialog = false },
            onCopyCode = { code ->
                copyToClipboard(
                    "Google Apps Script",
                    code,
                    "Đã sao chép mã Apps Script — dán vào script.google.com",
                )
            },
        )
    }

    if (showA7IvGuideSheet) {
        SonyA7IvGuideSheet(
            ipAddress = uiState.networkStatus.ipAddress,
            ftpConfig = uiState.ftpConfig,
            onDismiss = { showA7IvGuideSheet = false },
        )
    }
}

@Composable
private fun StudioHeroHeader(
    uiState: MainUiState,
    onOpenGuide: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .height(152.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Image(
                painter = painterResource(id = R.drawable.img_studio_camera_banner_1796727944858),
                contentDescription = "Sony A7 IV Studio Pipeline",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            // Atmospheric left-to-right gradient scrim for crisp foreground legibility
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xF00A0C0F),
                                Color(0xC80A0C0F),
                                Color(0x520A0C0F),
                            ),
                        ),
                    ),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Live Station Status Pill
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (uiState.ftpState.isRunning) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (uiState.ftpState.isRunning) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            StatusDot(
                                color = if (uiState.ftpState.isRunning) {
                                    StatusSuccess
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                sizeDp = 7,
                            )
                            Text(
                                text = if (uiState.ftpState.isRunning) {
                                    "LIVE • ${uiState.networkStatus.ipAddress}:${uiState.ftpState.activePort}"
                                } else {
                                    "STANDBY • A7 IV"
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (uiState.ftpState.isRunning) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = onOpenGuide,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("open_a7iv_guide_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                            contentDescription = "Hướng dẫn cài đặt Sony A7 IV",
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.guide_button),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "FTP → Trễ ${uiState.retouchSettings.delaySeconds}s → Retouch ML Kit/OpenCV → Drive → Dọn tạm",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
