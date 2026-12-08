package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.LogLevel
import com.example.model.PhotoPipelineItem
import com.example.model.PhotoTaskStatus
import com.example.model.PipelineLogEntry
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusSuccessContainer
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StatusWarningContainer
import java.io.File
import java.util.Locale

@Composable
fun LiveQueueAndLogsCard(
    queueItems: List<PhotoPipelineItem>,
    logs: List<PipelineLogEntry>,
    completedCount: Int,
    onPickTestPhoto: () -> Unit,
    onSkipCountdown: () -> Unit,
    onRetryItem: (String) -> Unit,
    onClearCompleted: () -> Unit,
) {
    val activeCount = queueItems.count {
        it.status !is PhotoTaskStatus.CompletedAndDeleted && it.status !is PhotoTaskStatus.Failed
    }
    val hasCompleted = queueItems.any { it.status is PhotoTaskStatus.CompletedAndDeleted }

    StudioCard(modifier = Modifier.testTag("live_queue_logs_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SectionHeader(
                icon = Icons.Default.Terminal,
                iconTint = MaterialTheme.colorScheme.secondary,
                title = stringResource(R.string.queue_title),
                subtitle = "Đang xử lý: $activeCount • Đã xong: $completedCount",
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (hasCompleted) {
                            IconButton(
                                onClick = onClearCompleted,
                                modifier = Modifier.testTag("queue_clear_completed_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = "Dọn danh sách đã hoàn tất",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onPickTestPhoto,
                            modifier = Modifier.testTag("queue_pick_test_photo_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.AddPhotoAlternate,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.queue_test_photo),
                                maxLines = 1,
                            )
                        }
                    }
                },
            )

            if (queueItems.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoCamera,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            modifier = Modifier.size(34.dp),
                        )
                        Text(
                            text = stringResource(R.string.queue_empty_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.queue_empty_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    queueItems.take(12).forEach { item ->
                        PhotoQueueItemRow(
                            item = item,
                            onSkipCountdown = onSkipCountdown,
                            onRetry = { onRetryItem(item.id) },
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Monospace Live Activity Log Console
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "NHẬT KÝ HỆ THỐNG (LIVE LOGS)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (logs.isEmpty()) {
                            Text(
                                text = "Chưa có sự kiện nào.",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            logs.take(10).forEach { entry ->
                                val levelColor = when (entry.level) {
                                    LogLevel.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                                    LogLevel.SUCCESS -> StatusSuccess
                                    LogLevel.WARNING -> StatusWarning
                                    LogLevel.ERROR -> StatusError
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text(
                                        text = entry.timestamp,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    )
                                    Text(
                                        text = entry.message,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = levelColor,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoQueueItemRow(
    item: PhotoPipelineItem,
    onSkipCountdown: () -> Unit,
    onRetry: () -> Unit,
) {
    val (statusLabel, statusColor, containerColor) = when (val st = item.status) {
        is PhotoTaskStatus.WaitingInQueue -> Triple(
            "Đang chờ trong hàng đợi...",
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceContainerHigh,
        )

        is PhotoTaskStatus.CountingDown -> Triple(
            "Đang đếm ngược ${st.remainingSeconds}s / ${st.totalSeconds}s",
            StatusWarning,
            StatusWarningContainer,
        )

        is PhotoTaskStatus.Retouching -> Triple(
            "Đang Retouch: ${st.stageDetail}",
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer,
        )

        is PhotoTaskStatus.UploadingToDrive -> Triple(
            "Đang tải lên Drive (${st.folderName})...",
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer,
        )

        is PhotoTaskStatus.CompletedAndDeleted -> Triple(
            "Đã xóa file tạm & Hoàn tất (${st.facesDetected} mặt • ${st.processingTimeMs}ms)",
            StatusSuccess,
            StatusSuccessContainer,
        )

        is PhotoTaskStatus.Failed -> Triple(
            st.reason,
            StatusError,
            StatusErrorContainer,
        )
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queue_item_${item.id}"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Thumbnail preview while file exists locally, or crisp status icon once deleted
                val localFile = File(item.sourceFilePath)
                if (item.status !is PhotoTaskStatus.CompletedAndDeleted && localFile.exists()) {
                    AsyncImage(
                        model = localFile,
                        contentDescription = item.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(containerColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        val icon = when (item.status) {
                            is PhotoTaskStatus.CompletedAndDeleted -> Icons.Default.CheckCircle
                            is PhotoTaskStatus.Failed -> Icons.Default.ErrorOutline
                            is PhotoTaskStatus.UploadingToDrive -> Icons.Default.CloudUpload
                            is PhotoTaskStatus.Retouching -> Icons.Default.AutoAwesome
                            else -> Icons.Default.HourglassTop
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = item.fileName,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = formatFileSize(item.fileSizeBytes),
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                    )
                }

                when (val st = item.status) {
                    is PhotoTaskStatus.CountingDown -> {
                        TextButton(
                            onClick = onSkipCountdown,
                            modifier = Modifier.testTag("queue_skip_countdown_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.FastForward,
                                contentDescription = "Xử lý ngay",
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Ngay")
                        }
                    }

                    is PhotoTaskStatus.Failed -> {
                        if (st.canRetry) {
                            IconButton(
                                onClick = onRetry,
                                modifier = Modifier.testTag("queue_retry_button_${item.id}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Thử lại",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    else -> Unit
                }
            }

            // Progress bar for active pipeline stages
            when (val st = item.status) {
                is PhotoTaskStatus.CountingDown -> {
                    val progress = if (st.totalSeconds > 0) {
                        1f - (st.remainingSeconds.toFloat() / st.totalSeconds.toFloat())
                    } else {
                        1f
                    }
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        color = StatusWarning,
                        trackColor = StatusWarningContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                    )
                }

                is PhotoTaskStatus.Retouching -> {
                    LinearProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                    )
                }

                is PhotoTaskStatus.UploadingToDrive -> {
                    LinearProgressIndicator(
                        color = MaterialTheme.colorScheme.secondary,
                        trackColor = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                    )
                }

                else -> Unit
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    return when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
