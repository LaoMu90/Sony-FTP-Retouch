package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FaceRetouchingNatural
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WbAuto
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.drive.GoogleDriveHelper
import com.example.model.DriveAccountState
import com.example.model.DriveUploadMode
import com.example.model.FtpServerConfig
import com.example.model.FtpServerState
import com.example.model.NetworkStatus
import com.example.model.RetouchSettings
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusSuccessContainer
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StatusWarningContainer
import kotlin.math.roundToInt

@Composable
fun StudioCard(
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.outlineVariant,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Box(modifier = Modifier.padding(18.dp)) {
            content()
        }
    }
}

@Composable
fun SectionHeader(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun FtpServerCard(
    ftpConfig: FtpServerConfig,
    ftpState: FtpServerState,
    networkStatus: NetworkStatus,
    onToggleServer: () -> Unit,
    onOpenHotspotSettings: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onEditConfig: () -> Unit,
    onCopyCredentials: () -> Unit,
) {
    var showPassword by remember { mutableStateOf(false) }

    val borderAccent by animateColorAsState(
        targetValue = if (ftpState.isRunning) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant
        },
        label = "ftpBorderColor",
    )

    StudioCard(
        accentColor = borderAccent,
        modifier = Modifier.testTag("ftp_server_card"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SectionHeader(
                icon = Icons.Default.Router,
                iconTint = if (ftpState.isRunning) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                title = stringResource(R.string.ftp_server_title),
                subtitle = if (ftpState.isRunning) {
                    "Apache FtpServer • ${ftpState.activeConnections} kết nối"
                } else {
                    "Chạm công tắc để mở cổng nhận ảnh"
                },
                trailing = {
                    Switch(
                        checked = ftpState.isRunning,
                        onCheckedChange = { onToggleServer() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.testTag("ftp_server_switch"),
                    )
                },
            )

            // Hotspot detection banner & quick Settings button
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (networkStatus.isHotspotLikelyActive) {
                    StatusSuccessContainer
                } else {
                    StatusWarningContainer
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.WifiTethering,
                        contentDescription = null,
                        tint = if (networkStatus.isHotspotLikelyActive) StatusSuccess else StatusWarning,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (networkStatus.isHotspotLikelyActive) {
                                stringResource(R.string.ftp_hotspot_active)
                            } else {
                                stringResource(R.string.ftp_hotspot_inactive)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (networkStatus.isHotspotLikelyActive) StatusSuccess else StatusWarning,
                        )
                        Text(
                            text = "Giao diện: ${networkStatus.interfaceName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onRefreshNetwork,
                        modifier = Modifier.testTag("ftp_refresh_ip_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Quét lại IP Hotspot",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            // 2x2 Monospace Telemetry Grid for Sony A7 IV entry
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TelemetryTile(
                        label = "IP ADDRESS",
                        value = networkStatus.ipAddress,
                        valueColor = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1.45f),
                    )
                    TelemetryTile(
                        label = "PORT",
                        value = ftpConfig.port.toString(),
                        valueColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(0.75f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TelemetryTile(
                        label = "USERNAME",
                        value = ftpConfig.username,
                        modifier = Modifier.weight(1f),
                    )
                    TelemetryTile(
                        label = "PASSWORD",
                        value = if (showPassword) ftpConfig.password else "•".repeat(ftpConfig.password.length.coerceAtLeast(6)),
                        trailingIcon = {
                            IconButton(
                                onClick = { showPassword = !showPassword },
                                modifier = Modifier
                                    .size(32.dp)
                                    .testTag("ftp_toggle_password_visibility"),
                            ) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassword) "Ẩn mật khẩu" else "Hiện mật khẩu",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (!ftpState.lastError.isNullOrBlank()) {
                Text(
                    text = "Lỗi: ${ftpState.lastError}",
                    style = MaterialTheme.typography.bodySmall,
                    color = StatusError,
                )
            }

            // Action Buttons Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onOpenHotspotSettings,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ftp_open_hotspot_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.WifiTethering,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Hotspot",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                OutlinedButton(
                    onClick = onEditConfig,
                    modifier = Modifier.testTag("ftp_edit_config_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Sửa cổng & tài khoản",
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Sửa")
                }

                OutlinedButton(
                    onClick = onCopyCredentials,
                    modifier = Modifier.testTag("ftp_copy_credentials_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Sao chép thông số FTP",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = value,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyLarge,
                    color = valueColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (trailingIcon != null) {
                trailingIcon()
            }
        }
    }
}

@Composable
fun GoogleDriveCard(
    driveState: DriveAccountState,
    onSelectMode: (DriveUploadMode) -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onOpenFolderPicker: () -> Unit,
    onSaveAppsScriptConfig: (scriptUrl: String, folderLink: String, secret: String) -> Unit,
    onOpenAppsScriptGuide: () -> Unit,
    onCopySha1Info: (packageName: String, sha1: String) -> Unit,
) {
    val context = LocalContext.current
    val isAppsScriptReady = driveState.uploadMode == DriveUploadMode.APPS_SCRIPT_BRIDGE &&
        GoogleDriveHelper.isValidAppsScriptUrl(driveState.appsScriptUrl) &&
        GoogleDriveHelper.extractDriveFolderId(driveState.pastedFolderLink) != null
    val isReady = (driveState.uploadMode == DriveUploadMode.OAUTH_GOOGLE_SIGN_IN && driveState.isSignedIn) ||
        isAppsScriptReady

    var scriptUrlInput by remember(driveState.appsScriptUrl) { mutableStateOf(driveState.appsScriptUrl) }
    var folderLinkInput by remember(driveState.pastedFolderLink) { mutableStateOf(driveState.pastedFolderLink) }
    var secretInput by remember(driveState.appsScriptSecret) { mutableStateOf(driveState.appsScriptSecret) }

    StudioCard(
        accentColor = if (isReady) {
            MaterialTheme.colorScheme.secondary
        } else {
            MaterialTheme.colorScheme.outlineVariant
        },
        modifier = Modifier.testTag("google_drive_card"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SectionHeader(
                icon = if (isReady) Icons.Default.CloudDone else Icons.Default.CloudUpload,
                iconTint = MaterialTheme.colorScheme.secondary,
                title = stringResource(R.string.drive_title),
                subtitle = when {
                    driveState.uploadMode == DriveUploadMode.APPS_SCRIPT_BRIDGE && isAppsScriptReady ->
                        "Apps Script sẵn sàng • Không cần đăng nhập OAuth"
                    driveState.uploadMode == DriveUploadMode.APPS_SCRIPT_BRIDGE ->
                        "Dán link thư mục Drive + URL Apps Script Web App"
                    driveState.isSignedIn ->
                        driveState.email ?: "Đã kết nối Drive REST v3"
                    else ->
                        "Hỗ trợ Google Sign-In hoặc dán link qua Apps Script"
                },
                trailing = {
                    if (driveState.uploadMode == DriveUploadMode.OAUTH_GOOGLE_SIGN_IN && driveState.isSignedIn) {
                        IconButton(
                            onClick = onSignOut,
                            modifier = Modifier.testTag("drive_sign_out_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Logout,
                                contentDescription = stringResource(R.string.drive_sign_out),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )

            // Mode selector: Google OAuth vs Apps Script Bridge (no SHA-1 Console setup required)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = driveState.uploadMode == DriveUploadMode.OAUTH_GOOGLE_SIGN_IN,
                    onClick = { onSelectMode(DriveUploadMode.OAUTH_GOOGLE_SIGN_IN) },
                    label = {
                        Text(
                            text = "Google Sign-In",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.secondary,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("drive_mode_oauth_chip"),
                )
                FilterChip(
                    selected = driveState.uploadMode == DriveUploadMode.APPS_SCRIPT_BRIDGE,
                    onClick = { onSelectMode(DriveUploadMode.APPS_SCRIPT_BRIDGE) },
                    label = {
                        Text(
                            text = "Apps Script (Dán link)",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.secondary,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("drive_mode_apps_script_chip"),
                )
            }

            if (driveState.uploadMode == DriveUploadMode.OAUTH_GOOGLE_SIGN_IN) {
                if (!driveState.isSignedIn) {
                    Button(
                        onClick = onSignIn,
                        enabled = !driveState.isSigningIn,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("drive_sign_in_button"),
                    ) {
                        if (driveState.isSigningIn) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSecondary,
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Đang xác thực Google...")
                        } else {
                            Icon(
                                imageVector = Icons.Default.CloudUpload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.drive_sign_in))
                        }
                    }

                    if (driveState.isUnregisteredConsoleError) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = StatusWarningContainer,
                            border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Khắc phục nhanh lỗi UNREGISTERED_ON_API_CONSOLE",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = StatusWarning,
                                )
                                Text(
                                    text = "Package: ${context.packageName}\nSHA-1: ${driveState.appSigningSha1.ifBlank { "Đang đọc..." }}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            onCopySha1Info(context.packageName, driveState.appSigningSha1)
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("drive_copy_sha1_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Chép SHA-1", maxLines = 1)
                                    }
                                    Button(
                                        onClick = { onSelectMode(DriveUploadMode.APPS_SCRIPT_BRIDGE) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("drive_switch_to_apps_script_button"),
                                    ) {
                                        Text("Dùng Apps Script", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "THƯ MỤC ĐÍCH",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = driveState.selectedFolder?.name
                                        ?: stringResource(R.string.drive_no_folder),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = onOpenFolderPicker,
                                modifier = Modifier.testTag("drive_change_folder_button"),
                            ) {
                                Text("Chọn / Dán link")
                            }
                        }
                    }
                }
            } else {
                // Apps Script Web App Bridge Mode (Zero OAuth / Zero SHA-1 Console setup)
                val parsedId = GoogleDriveHelper.extractDriveFolderId(folderLinkInput)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = folderLinkInput,
                        onValueChange = { folderLinkInput = it },
                        label = { Text("Link thư mục Google Drive (hoặc Folder ID)") },
                        placeholder = { Text("https://drive.google.com/drive/folders/...") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                        },
                        supportingText = {
                            if (parsedId != null) {
                                Text(
                                    text = "Đã nhận Folder ID: $parsedId",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = StatusSuccess,
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("drive_apps_script_folder_input"),
                    )

                    OutlinedTextField(
                        value = scriptUrlInput,
                        onValueChange = { scriptUrlInput = it },
                        label = { Text("URL Apps Script Web App") },
                        placeholder = { Text("https://script.google.com/macros/s/.../exec") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("drive_apps_script_url_input"),
                    )

                    OutlinedTextField(
                        value = secretInput,
                        onValueChange = { secretInput = it },
                        label = { Text("Mã bảo mật Secret (tùy chọn)") },
                        placeholder = { Text("Khớp với EXPECTED_SECRET trong script") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("drive_apps_script_secret_input"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onOpenAppsScriptGuide,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("drive_open_apps_script_guide_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Code,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Lấy mã Script", maxLines = 1)
                        }
                        Button(
                            onClick = {
                                onSaveAppsScriptConfig(scriptUrlInput, folderLinkInput, secretInput)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = MaterialTheme.colorScheme.onSecondary,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("drive_save_apps_script_button"),
                        ) {
                            Text("Lưu kết nối")
                        }
                    }
                }
            }

            if (!driveState.errorMessage.isNullOrBlank()) {
                Text(
                    text = driveState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = StatusError,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RetouchConfigCard(
    settings: RetouchSettings,
    onSkinSmoothingChange: (Int) -> Unit,
    onAutoWhiteBalanceToggle: (Boolean) -> Unit,
    onBlemishRemovalToggle: (Boolean) -> Unit,
    onDelaySecondsChange: (Int) -> Unit,
) {
    var delayText by remember(settings.delaySeconds) {
        mutableStateOf(settings.delaySeconds.toString())
    }

    StudioCard(modifier = Modifier.testTag("retouch_config_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SectionHeader(
                icon = Icons.Default.Tune,
                iconTint = MaterialTheme.colorScheme.primary,
                title = stringResource(R.string.retouch_title),
                subtitle = "ML Kit Face Contours + OpenCV Bilateral & LAB",
            )

            // Skin Smoothing Slider (0 - 100%)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.FaceRetouchingNatural,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.retouch_skin_label),
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = "${settings.skinSmoothingPercent}% • ${settings.smoothingLevelLabel}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }

                Slider(
                    value = settings.skinSmoothingPercent.toFloat(),
                    onValueChange = { onSkinSmoothingChange(it.roundToInt()) },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("retouch_skin_slider"),
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val presets = listOf(
                        "Tắt (0%)" to 0,
                        "Low (30%)" to 30,
                        "Medium (60%)" to 60,
                        "High (85%)" to 85,
                    )
                    presets.forEach { (label, value) ->
                        val selected = kotlin.math.abs(settings.skinSmoothingPercent - value) <= 4
                        FilterChip(
                            selected = selected,
                            onClick = { onSkinSmoothingChange(value) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.testTag("retouch_preset_$value"),
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Auto White Balance Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Default.WbAuto,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.retouch_awb_label),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.retouch_awb_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = settings.autoWhiteBalance,
                    onCheckedChange = onAutoWhiteBalanceToggle,
                    modifier = Modifier.testTag("retouch_awb_switch"),
                )
            }

            // Blemish Removal Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoFixHigh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.retouch_blemish_label),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.retouch_blemish_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = settings.blemishRemoval,
                    onCheckedChange = onBlemishRemovalToggle,
                    modifier = Modifier.testTag("retouch_blemish_switch"),
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Safe Delay Input (default 30s)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Timer,
                        contentDescription = null,
                        tint = StatusWarning,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.retouch_delay_label),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = "Tránh xung đột khi máy ảnh ghi liên thanh",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(
                        value = delayText,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(3)
                            delayText = digits
                            digits.toIntOrNull()?.let { onDelaySecondsChange(it) }
                        },
                        singleLine = true,
                        suffix = { Text("s", fontFamily = JetBrainsMonoFontFamily) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .width(96.dp)
                            .testTag("retouch_delay_input"),
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0, 15, 30, 60).forEach { sec ->
                        FilterChip(
                            selected = settings.delaySeconds == sec,
                            onClick = {
                                delayText = sec.toString()
                                onDelaySecondsChange(sec)
                            },
                            label = {
                                Text(
                                    text = if (sec == 0) "Ngay (0s)" else "${sec}s",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            modifier = Modifier.testTag("retouch_delay_chip_$sec"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun StatusDot(color: Color, sizeDp: Int = 8) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(color),
    )
}
