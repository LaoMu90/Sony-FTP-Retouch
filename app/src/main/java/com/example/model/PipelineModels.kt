package com.example.model

import java.util.UUID

data class FtpServerConfig(
    val port: Int = 2121,
    val username: String = "sony",
    val password: String = "a7iv2026",
)

data class RetouchSettings(
    val skinSmoothingPercent: Int = 55,
    val autoWhiteBalance: Boolean = true,
    val blemishRemoval: Boolean = true,
    val delaySeconds: Int = 30,
) {
    val smoothingLevelLabel: String
        get() = when {
            skinSmoothingPercent == 0 -> "Tắt"
            skinSmoothingPercent <= 35 -> "Nhẹ (Low)"
            skinSmoothingPercent <= 70 -> "Vừa (Medium)"
            else -> "Cao (High)"
        }
}

enum class DriveUploadMode {
    OAUTH_GOOGLE_SIGN_IN,
    APPS_SCRIPT_BRIDGE,
}

data class DriveFolder(
    val id: String,
    val name: String,
)

data class DriveAccountState(
    val uploadMode: DriveUploadMode = DriveUploadMode.OAUTH_GOOGLE_SIGN_IN,
    val isSignedIn: Boolean = false,
    val isSigningIn: Boolean = false,
    val email: String? = null,
    val displayName: String? = null,
    val selectedFolder: DriveFolder? = null,
    val availableFolders: List<DriveFolder> = emptyList(),
    val isLoadingFolders: Boolean = false,
    val appsScriptUrl: String = "",
    val appsScriptSecret: String = "",
    val pastedFolderLink: String = "",
    val appSigningSha1: String = "",
    val isUnregisteredConsoleError: Boolean = false,
    val errorMessage: String? = null,
)

data class NetworkStatus(
    val ipAddress: String = "192.168.43.1",
    val interfaceName: String = "chưa xác định",
    val isHotspotLikelyActive: Boolean = false,
    val isUsingFallbackIp: Boolean = true,
    val allInterfaces: List<Pair<String, String>> = emptyList(),
)

data class FtpServerState(
    val isRunning: Boolean = false,
    val activePort: Int = 2121,
    val activeUsername: String = "sony",
    val rootDirectoryPath: String = "",
    val activeConnections: Int = 0,
    val lastError: String? = null,
)

sealed class PhotoTaskStatus {
    data object WaitingInQueue : PhotoTaskStatus()
    data class CountingDown(val remainingSeconds: Int, val totalSeconds: Int) : PhotoTaskStatus()
    data class Retouching(val stageDetail: String) : PhotoTaskStatus()
    data class UploadingToDrive(val folderName: String) : PhotoTaskStatus()
    data class CompletedAndDeleted(
        val driveFileId: String,
        val facesDetected: Int,
        val processingTimeMs: Long,
    ) : PhotoTaskStatus()

    data class Failed(
        val reason: String,
        val canRetry: Boolean = true,
    ) : PhotoTaskStatus()
}

data class PhotoPipelineItem(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val sourceFilePath: String,
    val retouchedFilePath: String? = null,
    val fileSizeBytes: Long,
    val receivedAtMs: Long = System.currentTimeMillis(),
    val status: PhotoTaskStatus = PhotoTaskStatus.WaitingInQueue,
)

enum class LogLevel {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

data class PipelineLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: String,
    val level: LogLevel,
    val message: String,
)

data class MainUiState(
    val ftpConfig: FtpServerConfig = FtpServerConfig(),
    val ftpState: FtpServerState = FtpServerState(),
    val networkStatus: NetworkStatus = NetworkStatus(),
    val retouchSettings: RetouchSettings = RetouchSettings(),
    val driveState: DriveAccountState = DriveAccountState(),
    val queueItems: List<PhotoPipelineItem> = emptyList(),
    val logs: List<PipelineLogEntry> = emptyList(),
    val completedCount: Int = 0,
    val failedCount: Int = 0,
    val activeProcessingId: String? = null,
)
