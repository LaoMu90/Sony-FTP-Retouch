package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.drive.GoogleDriveHelper
import com.example.model.DriveAccountState
import com.example.model.DriveFolder
import com.example.model.FtpServerConfig
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun FtpCredentialsDialog(
    initialConfig: FtpServerConfig,
    onDismiss: () -> Unit,
    onSave: (port: Int, username: String, password: String) -> Unit,
) {
    var portText by remember { mutableStateOf(initialConfig.port.toString()) }
    var username by remember { mutableStateOf(initialConfig.username) }
    var password by remember { mutableStateOf(initialConfig.password) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Text(
                text = "Cấu hình FTP Server",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { input ->
                        portText = input.filter { it.isDigit() }.take(5)
                        errorText = null
                    },
                    label = { Text("Cổng (Port 1024 - 65535)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ftp_port_input"),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = {
                        username = it
                        errorText = null
                    },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ftp_username_input"),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        errorText = null
                    },
                    label = { Text("Password") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ftp_password_input"),
                )
                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val portNum = portText.toIntOrNull()
                    when {
                        portNum == null || portNum !in 1024..65535 -> {
                            errorText = "Cổng phải nằm trong khoảng 1024 - 65535."
                        }
                        username.trim().isEmpty() -> {
                            errorText = "Username không được để trống."
                        }
                        password.trim().length < 4 -> {
                            errorText = "Password cần tối thiểu 4 ký tự."
                        }
                        else -> {
                            onSave(portNum, username.trim(), password.trim())
                            onDismiss()
                        }
                    }
                },
                modifier = Modifier.testTag("ftp_save_config_button"),
            ) {
                Text("Lưu cấu hình")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        },
    )
}

@Composable
fun DriveFolderPickerDialog(
    driveState: DriveAccountState,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onSelectFolder: (DriveFolder) -> Unit,
    onCreateFolder: (String) -> Unit,
    onApplyFolderLink: (String) -> Unit,
) {
    var newFolderName by remember { mutableStateOf("") }
    var sharedLinkInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Chọn hoặc dán link thư mục",
                    style = MaterialTheme.typography.titleMedium,
                )
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("drive_refresh_folders_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Tải lại danh sách thư mục",
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Dán link thư mục được chia sẻ quyền Editor
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = sharedLinkInput,
                        onValueChange = { sharedLinkInput = it },
                        placeholder = { Text("Dán link thư mục Drive chia sẻ...") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("drive_paste_folder_link_input"),
                    )
                    Button(
                        onClick = {
                            if (sharedLinkInput.isNotBlank()) {
                                onApplyFolderLink(sharedLinkInput.trim())
                                onDismiss()
                            }
                        },
                        enabled = GoogleDriveHelper.extractDriveFolderId(sharedLinkInput) != null && !driveState.isLoadingFolders,
                        modifier = Modifier.testTag("drive_apply_folder_link_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Link,
                            contentDescription = "Áp dụng link thư mục",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                // Tạo thư mục mới
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        placeholder = { Text("Hoặc tạo thư mục mới...") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("drive_new_folder_input"),
                    )
                    Button(
                        onClick = {
                            if (newFolderName.isNotBlank()) {
                                onCreateFolder(newFolderName.trim())
                                newFolderName = ""
                            }
                        },
                        enabled = newFolderName.isNotBlank() && !driveState.isLoadingFolders,
                        modifier = Modifier.testTag("drive_create_folder_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CreateNewFolder,
                            contentDescription = "Tạo thư mục mới",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (driveState.isLoadingFolders) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Đang tải thư mục từ Drive...", style = MaterialTheme.typography.bodyMedium)
                    }
                } else if (driveState.availableFolders.isEmpty()) {
                    Text(
                        text = "Chưa tìm thấy thư mục nào. Hãy nhập tên ở trên để tạo thư mục đích mới.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(driveState.availableFolders, key = { it.id }) { folder ->
                            val isSelected = driveState.selectedFolder?.id == folder.id
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = if (isSelected) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.secondary)
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectFolder(folder)
                                        onDismiss()
                                    }
                                    .testTag("drive_folder_item_${folder.id}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = if (isSelected) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = folder.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Đang chọn",
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Đóng")
            }
        },
    )
}

@Composable
fun AppsScriptGuideDialog(
    onDismiss: () -> Unit,
    onCopyCode: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Text(
                text = "Cài Apps Script (1 phút, không cần SHA-1)",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "1. Mở script.google.com bằng tài khoản Google có quyền Editor trên thư mục Drive.\n" +
                        "2. Tạo dự án mới → dán đoạn mã bên dưới vào file Code.gs.\n" +
                        "3. Nhấn Deploy → New deployment → Web app → Execute as: Me → Who has access: Anyone → Deploy → sao chép URL Web App dán lại vào ứng dụng.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = GoogleDriveHelper.APPS_SCRIPT_TEMPLATE_CODE,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onCopyCode(GoogleDriveHelper.APPS_SCRIPT_TEMPLATE_CODE)
                    onDismiss()
                },
                modifier = Modifier.testTag("apps_script_copy_code_button"),
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Sao chép mã Script")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Đóng")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SonyA7IvGuideSheet(
    ipAddress: String,
    ftpConfig: FtpServerConfig,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.CameraAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column {
                    Text(
                        text = "Cấu hình nhanh trên Sony A7 IV",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "Thông số khớp trực tiếp với trạm FTP hiện tại",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            GuideStepCard(
                stepNumber = "01",
                title = "Kết nối Wi-Fi Hotspot điện thoại",
                lines = listOf(
                    "Bật Điểm phát sóng Wi-Fi (Hotspot 5GHz) trên điện thoại Android.",
                    "Trên Sony A7 IV: MENU → Network (Biểu tượng quả địa cầu) → Wi-Fi → Access Point Set.",
                    "Chọn tên Hotspot của điện thoại và nhập mật khẩu Wi-Fi.",
                ),
            )

            GuideStepCard(
                stepNumber = "02",
                title = "Cài đặt FTP Server (Server Setting)",
                lines = listOf(
                    "MENU → Network → Transfer/Remote → FTP Transfer Func. → Server Setting → Chọn Server 1.",
                    "Destination Settings:",
                    "• Host Name: $ipAddress",
                    "• Secure Protocol: Off (FTP nội bộ qua Hotspot riêng)",
                    "• Port: ${ftpConfig.port}",
                    "• Destination Directory: / (Thư mục gốc)",
                    "• User Info Setting: User = ${ftpConfig.username} | Password = ${ftpConfig.password}",
                ),
            )

            GuideStepCard(
                stepNumber = "03",
                title = "Bật truyền ảnh tự động (Auto FTP Transfer)",
                lines = listOf(
                    "Quay lại FTP Transfer Func.:",
                    "• FTP Function: On",
                    "• Auto FTP Transfer: On (tự bắn ngay sau mỗi lần bấm cò)",
                    "• RAW+J/H Transfer Target: JPEG/HEIF Only (nhẹ & tốc độ cao nhất)",
                    "• Chụp thử 1 tấm — ảnh sẽ xuất hiện ngay tại Hàng đợi trực tiếp trên điện thoại!",
                ),
            )

            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 16.dp)
                    .testTag("guide_close_button"),
            ) {
                Text("Đã hiểu, quay lại bảng điều khiển")
            }
        }
    }
}

@Composable
private fun GuideStepCard(
    stepNumber: String,
    title: String,
    lines: List<String>,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = stepNumber,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            lines.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
