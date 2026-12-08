package com.example.viewmodel

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppPreferencesRepository
import com.example.drive.DriveAuthResult
import com.example.drive.DriveUploadResult
import com.example.drive.GoogleDriveHelper
import com.example.model.DriveFolder
import com.example.model.DriveUploadMode
import com.example.model.FtpServerConfig
import com.example.model.LogLevel
import com.example.model.MainUiState
import com.example.model.PhotoPipelineItem
import com.example.model.PhotoTaskStatus
import com.example.model.PipelineLogEntry
import com.example.model.RetouchSettings
import com.example.network.NetworkUtils
import com.example.processor.ImageRetouchProcessor
import com.example.service.FtpEventBus
import com.example.service.FtpForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ViewModel trung tâm quản lý StateFlow và hàng đợi xử lý tuần tự (Sequential Pipeline):
 * Nhận file từ FtpEventBus -> Đếm ngược an toàn (mặc định 30s) -> Retouch (ML Kit + OpenCV)
 * -> Upload Google Drive (OAuth2 hoặc Apps Script Bridge) -> Xác nhận HTTP 200 OK & fileId -> Tự động xóa file cục bộ.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefsRepo = AppPreferencesRepository(appContext)
    private val retouchProcessor = ImageRetouchProcessor()
    private val driveHelper = GoogleDriveHelper(appContext)

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _driveConsentIntent = MutableSharedFlow<PendingIntent>(extraBufferCapacity = 4)
    val driveConsentIntent: SharedFlow<PendingIntent> = _driveConsentIntent.asSharedFlow()

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    // Hàng đợi tuần tự FIFO: đảm bảo tại mỗi thời điểm chỉ có 1 ảnh được giải mã & retouch, chống tràn RAM khi chụp liên thanh.
    private val sequentialPipelineChannel = Channel<String>(capacity = Channel.UNLIMITED)
    private val skipCurrentCountdown = AtomicBoolean(false)

    private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    init {
        loadPersistedSettings()
        observeFtpServiceEvents()
        startSequentialPipelineWorker()
        refreshNetworkStatus()
        addLog(LogLevel.INFO, "Trạm Sony FTP Retouch sẵn sàng. Bật FTP Server để kết nối Sony A7 IV.")
    }

    private fun loadPersistedSettings() {
        viewModelScope.launch {
            val saved = prefsRepo.settingsFlow.first()
            val sha1 = GoogleDriveHelper.getAppSigningSha1(appContext)
            _uiState.update { state ->
                state.copy(
                    ftpConfig = saved.ftpConfig,
                    retouchSettings = saved.retouchSettings,
                    driveState = state.driveState.copy(
                        uploadMode = saved.driveUploadMode,
                        selectedFolder = saved.selectedDriveFolder,
                        email = saved.lastSignedInEmail,
                        appsScriptUrl = saved.appsScriptUrl,
                        appsScriptSecret = saved.appsScriptSecret,
                        pastedFolderLink = saved.pastedFolderLink,
                        appSigningSha1 = sha1,
                    ),
                )
            }
            // Kiểm tra phiên Google Drive im lặng nếu đang dùng OAuth và trước đó đã đăng nhập
            if (saved.driveUploadMode == DriveUploadMode.OAUTH_GOOGLE_SIGN_IN &&
                !saved.lastSignedInEmail.isNullOrBlank()
            ) {
                attemptSilentDriveRestore()
            }
        }
    }

    private fun observeFtpServiceEvents() {
        viewModelScope.launch {
            FtpEventBus.serverState.collect { serverState ->
                _uiState.update { it.copy(ftpState = serverState) }
            }
        }

        viewModelScope.launch {
            FtpEventBus.serviceLogs.collect { (level, msg) ->
                addLog(level, msg)
            }
        }

        viewModelScope.launch {
            FtpEventBus.incomingFiles.collect { file ->
                enqueueIncomingFile(file)
            }
        }
    }

    /**
     * Worker duy nhất chạy tuần tự từng ảnh trong Channel (Sequential Pipeline)
     * giúp giải phóng triệt để Bitmap & OpenCV Mat sau mỗi tấm trước khi nạp tấm kế tiếp.
     */
    private fun startSequentialPipelineWorker() {
        viewModelScope.launch(Dispatchers.IO) {
            for (itemId in sequentialPipelineChannel) {
                val item = _uiState.value.queueItems.find { it.id == itemId } ?: continue
                if (item.status is PhotoTaskStatus.CompletedAndDeleted) continue
                processSinglePhotoSequentially(item)
            }
        }
    }

    private suspend fun processSinglePhotoSequentially(item: PhotoPipelineItem) {
        _uiState.update { it.copy(activeProcessingId = item.id) }
        skipCurrentCountdown.set(false)

        val sourceFile = File(item.sourceFilePath)
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            markItemFailed(item.id, "File gốc không còn tồn tại trên bộ nhớ.", canRetry = false)
            _uiState.update { it.copy(activeProcessingId = null) }
            return
        }

        // BƯỚC 1: Độ trễ an toàn (mặc định 30 giây, tùy chỉnh trên UI)
        val delaySecs = _uiState.value.retouchSettings.delaySeconds
        if (delaySecs > 0) {
            addLog(LogLevel.INFO, "[${item.fileName}] Đợi độ trễ an toàn ${delaySecs}s trước khi Retouch...")
            for (remaining in delaySecs downTo 1) {
                if (skipCurrentCountdown.get()) {
                    addLog(LogLevel.INFO, "[${item.fileName}] Bỏ qua đếm ngược, bắt đầu Retouch ngay.")
                    break
                }
                updateItemStatus(
                    item.id,
                    PhotoTaskStatus.CountingDown(remainingSeconds = remaining, totalSeconds = delaySecs),
                )
                delay(1000L)
            }
        }

        // BƯỚC 2: Tự động Retouch On-device (ML Kit Face Contours + OpenCV LAB AWB + Bilateral/Spot Healing)
        val retouchSettings = _uiState.value.retouchSettings
        val tempDir = FtpForegroundService.getRetouchTempDir(appContext)
        updateItemStatus(item.id, PhotoTaskStatus.Retouching("Khởi tạo bộ xử lý..."))
        addLog(
            LogLevel.INFO,
            "[${item.fileName}] Bắt đầu Retouch (Da: ${retouchSettings.skinSmoothingPercent}%, AWB: ${if (retouchSettings.autoWhiteBalance) "Bật" else "Tắt"}).",
        )

        val retouchResult = try {
            retouchProcessor.processImage(
                sourceFile = sourceFile,
                outputDir = tempDir,
                settings = retouchSettings,
                onStageUpdate = { stage ->
                    updateItemStatus(item.id, PhotoTaskStatus.Retouching(stage))
                },
            )
        } catch (ex: Exception) {
            val reason = "Lỗi Retouch: ${ex.localizedMessage ?: "Không xác định"}"
            markItemFailed(item.id, reason, canRetry = true)
            _uiState.update { it.copy(activeProcessingId = null) }
            return
        }

        updateItemRetouchedPath(item.id, retouchResult.outputFile.absolutePath)
        addLog(
            LogLevel.INFO,
            "[${item.fileName}] Retouch xong (${retouchResult.facesDetected} khuôn mặt, ${retouchResult.elapsedMs}ms).",
        )

        // BƯỚC 3: Upload lên Google Drive (OAuth2 REST v3 hoặc Apps Script Web App)
        val driveState = _uiState.value.driveState
        val uploadName = "${sourceFile.nameWithoutExtension}_retouch.jpg"

        val uploadResult = when (driveState.uploadMode) {
            DriveUploadMode.OAUTH_GOOGLE_SIGN_IN -> {
                val selectedFolder = driveState.selectedFolder
                val folderDisplay = selectedFolder?.name ?: "Thư mục gốc Drive"
                if (!driveHelper.hasActiveToken()) {
                    markItemFailed(
                        item.id,
                        "Chưa đăng nhập Google Drive. Ảnh đã được giữ an toàn để thử lại sau.",
                        canRetry = true,
                    )
                    runCatching { retouchResult.outputFile.delete() }
                    _uiState.update { it.copy(activeProcessingId = null) }
                    return
                }
                updateItemStatus(item.id, PhotoTaskStatus.UploadingToDrive(folderDisplay))
                addLog(LogLevel.INFO, "[${item.fileName}] Đang tải lên Google Drive ($folderDisplay)...")
                driveHelper.uploadJpegFile(
                    jpegFile = retouchResult.outputFile,
                    uploadFileName = uploadName,
                    destinationFolderId = selectedFolder?.id,
                )
            }

            DriveUploadMode.APPS_SCRIPT_BRIDGE -> {
                val scriptUrl = driveState.appsScriptUrl.trim()
                val folderId = GoogleDriveHelper.extractDriveFolderId(driveState.pastedFolderLink)
                if (!GoogleDriveHelper.isValidAppsScriptUrl(scriptUrl) || folderId == null) {
                    markItemFailed(
                        item.id,
                        "Thiếu URL Apps Script hoặc Link thư mục Drive hợp lệ. Ảnh gốc được giữ nguyên để thử lại.",
                        canRetry = true,
                    )
                    runCatching { retouchResult.outputFile.delete() }
                    _uiState.update { it.copy(activeProcessingId = null) }
                    return
                }
                updateItemStatus(item.id, PhotoTaskStatus.UploadingToDrive("Apps Script (${folderId.take(8)}…)"))
                addLog(LogLevel.INFO, "[${item.fileName}] Đang tải lên Drive qua Apps Script...")
                driveHelper.uploadViaAppsScript(
                    scriptUrl = scriptUrl,
                    secret = driveState.appsScriptSecret,
                    jpegFile = retouchResult.outputFile,
                    uploadFileName = uploadName,
                    folderId = folderId,
                )
            }
        }

        // BƯỚC 4: Xác thực HTTP 200 OK & fileId rồi mới xóa tự động cả file gốc và file tạm
        when (uploadResult) {
            is DriveUploadResult.Success -> {
                val originalDeleted = runCatching { sourceFile.delete() }.getOrDefault(false)
                val tempDeleted = runCatching { retouchResult.outputFile.delete() }.getOrDefault(false)

                updateItemStatus(
                    item.id,
                    PhotoTaskStatus.CompletedAndDeleted(
                        driveFileId = uploadResult.fileId,
                        facesDetected = retouchResult.facesDetected,
                        processingTimeMs = retouchResult.elapsedMs,
                    ),
                )
                _uiState.update { it.copy(completedCount = it.completedCount + 1) }

                val cleanupNote = if (originalDeleted && tempDeleted) {
                    "Đã xóa file gốc & file tạm"
                } else {
                    "Đã dọn bộ nhớ tạm"
                }
                addLog(
                    LogLevel.SUCCESS,
                    "[${item.fileName}] HTTP 200 OK (fileId=${uploadResult.fileId.take(10)}…) • $cleanupNote & Hoàn tất.",
                )
            }

            is DriveUploadResult.Failure -> {
                // Xóa file tạm retouch nếu cần, LUÔN GIỮ NGUYÊN file gốc FTP để thử lại an toàn
                runCatching { retouchResult.outputFile.delete() }
                if (uploadResult.isAuthExpired) {
                    _uiState.update { state ->
                        state.copy(
                            driveState = state.driveState.copy(
                                isSignedIn = false,
                                errorMessage = uploadResult.reason,
                            ),
                        )
                    }
                }
                markItemFailed(item.id, uploadResult.reason, canRetry = true)
            }
        }

        _uiState.update { it.copy(activeProcessingId = null) }
    }

    fun skipActiveCountdown() {
        skipCurrentCountdown.set(true)
    }

    fun toggleFtpServer() {
        val state = _uiState.value
        if (state.ftpState.isRunning) {
            FtpForegroundService.stop(appContext)
        } else {
            refreshNetworkStatus()
            FtpForegroundService.start(appContext, state.ftpConfig)
        }
    }

    fun updateFtpConfig(port: Int, username: String, password: String) {
        val sanitized = FtpServerConfig(
            port = port.coerceIn(1024, 65535),
            username = username.trim().ifBlank { "sony" },
            password = password.trim().ifBlank { "a7iv2026" },
        )
        _uiState.update { it.copy(ftpConfig = sanitized) }
        viewModelScope.launch {
            prefsRepo.saveFtpConfig(sanitized)
            if (_uiState.value.ftpState.isRunning) {
                addLog(LogLevel.INFO, "Khởi động lại FTP Server với cấu hình mới (Cổng ${sanitized.port})...")
                FtpForegroundService.start(appContext, sanitized)
            } else {
                addLog(LogLevel.INFO, "Đã lưu cấu hình FTP: Cổng ${sanitized.port}, User ${sanitized.username}")
            }
        }
    }

    fun refreshNetworkStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val status = NetworkUtils.inspectNetworkStatus(appContext)
            _uiState.update { it.copy(networkStatus = status) }
        }
    }

    fun openHotspotSettings() {
        val opened = NetworkUtils.openHotspotSettings(appContext)
        if (!opened) {
            _toastMessage.tryEmit("Không thể mở cài đặt Hotspot tự động. Vui lòng mở trong Cài đặt máy.")
        }
    }

    fun updateSkinSmoothing(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        val updated = _uiState.value.retouchSettings.copy(skinSmoothingPercent = clamped)
        _uiState.update { it.copy(retouchSettings = updated) }
        persistRetouchSettings(updated)
    }

    fun toggleAutoWhiteBalance(enabled: Boolean) {
        val updated = _uiState.value.retouchSettings.copy(autoWhiteBalance = enabled)
        _uiState.update { it.copy(retouchSettings = updated) }
        persistRetouchSettings(updated)
    }

    fun toggleBlemishRemoval(enabled: Boolean) {
        val updated = _uiState.value.retouchSettings.copy(blemishRemoval = enabled)
        _uiState.update { it.copy(retouchSettings = updated) }
        persistRetouchSettings(updated)
    }

    fun updateDelaySeconds(seconds: Int) {
        val clamped = seconds.coerceIn(0, 300)
        val updated = _uiState.value.retouchSettings.copy(delaySeconds = clamped)
        _uiState.update { it.copy(retouchSettings = updated) }
        persistRetouchSettings(updated)
    }

    private fun persistRetouchSettings(settings: RetouchSettings) {
        viewModelScope.launch {
            prefsRepo.saveRetouchSettings(settings)
        }
    }

    // --- Google Drive OAuth, Shared Folder Link & Apps Script Bridge ---

    fun setDriveUploadMode(mode: DriveUploadMode) {
        _uiState.update {
            it.copy(
                driveState = it.driveState.copy(
                    uploadMode = mode,
                    errorMessage = null,
                    isUnregisteredConsoleError = false,
                ),
            )
        }
        viewModelScope.launch {
            prefsRepo.saveDriveUploadMode(mode)
            val label = if (mode == DriveUploadMode.APPS_SCRIPT_BRIDGE) {
                "Apps Script (Dán link thư mục)"
            } else {
                "Google Sign-In OAuth2"
            }
            addLog(LogLevel.INFO, "Đã chuyển chế độ tải lên Drive sang: $label")
        }
    }

    fun saveAppsScriptConfig(scriptUrl: String, folderLink: String, secret: String) {
        val trimmedUrl = scriptUrl.trim()
        val trimmedLink = folderLink.trim()
        val trimmedSecret = secret.trim()
        val parsedFolderId = GoogleDriveHelper.extractDriveFolderId(trimmedLink)

        val validationError = when {
            trimmedUrl.isNotEmpty() && !GoogleDriveHelper.isValidAppsScriptUrl(trimmedUrl) ->
                "URL Apps Script phải bắt đầu bằng https://script.google.com/macros/s/..."
            trimmedLink.isNotEmpty() && parsedFolderId == null ->
                "Link thư mục Drive không hợp lệ (ví dụ: https://drive.google.com/drive/folders/...)."
            else -> null
        }

        _uiState.update { state ->
            state.copy(
                driveState = state.driveState.copy(
                    appsScriptUrl = trimmedUrl,
                    appsScriptSecret = trimmedSecret,
                    pastedFolderLink = trimmedLink,
                    errorMessage = validationError,
                ),
            )
        }
        viewModelScope.launch {
            prefsRepo.saveAppsScriptConfig(trimmedUrl, trimmedSecret, trimmedLink)
            if (validationError == null && trimmedUrl.isNotEmpty() && parsedFolderId != null) {
                addLog(LogLevel.SUCCESS, "Đã lưu cấu hình Apps Script • Folder ID: ${parsedFolderId.take(12)}…")
            }
        }
    }

    fun applySharedFolderLink(rawLinkOrId: String) {
        val folderId = GoogleDriveHelper.extractDriveFolderId(rawLinkOrId)
        if (folderId == null) {
            _uiState.update {
                it.copy(
                    driveState = it.driveState.copy(
                        errorMessage = "Không nhận diện được ID thư mục từ link Google Drive đã dán.",
                    ),
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(driveState = it.driveState.copy(isLoadingFolders = true, errorMessage = null))
            }
            val result = driveHelper.verifyFolderById(folderId)
            result.fold(
                onSuccess = { folder ->
                    prefsRepo.saveSelectedDriveFolder(folder)
                    _uiState.update { state ->
                        state.copy(
                            driveState = state.driveState.copy(
                                selectedFolder = folder,
                                pastedFolderLink = rawLinkOrId.trim(),
                                isLoadingFolders = false,
                                errorMessage = null,
                            ),
                        )
                    }
                    addLog(LogLevel.SUCCESS, "Đã gắn thư mục chia sẻ: ${folder.name} (${folder.id.take(10)}…)")
                },
                onFailure = { ex ->
                    _uiState.update { state ->
                        state.copy(
                            driveState = state.driveState.copy(
                                isLoadingFolders = false,
                                errorMessage = ex.localizedMessage,
                            ),
                        )
                    }
                    addLog(LogLevel.ERROR, "Lỗi xác minh link thư mục: ${ex.localizedMessage}")
                },
            )
        }
    }

    fun signInGoogleDrive() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    driveState = it.driveState.copy(
                        isSigningIn = true,
                        errorMessage = null,
                        isUnregisteredConsoleError = false,
                    ),
                )
            }
            when (val res = driveHelper.requestAuthorization()) {
                is DriveAuthResult.Authorized -> onDriveAuthorized(res)
                is DriveAuthResult.NeedsUserConsent -> {
                    _driveConsentIntent.tryEmit(res.pendingIntent)
                }

                is DriveAuthResult.Error -> {
                    _uiState.update {
                        it.copy(
                            driveState = it.driveState.copy(
                                isSigningIn = false,
                                errorMessage = res.message,
                                isUnregisteredConsoleError = res.isUnregisteredConsole,
                            ),
                        )
                    }
                    addLog(LogLevel.ERROR, "Đăng nhập Google Drive thất bại: ${res.message}")
                }
            }
        }
    }

    fun onGoogleConsentResult(data: Intent?) {
        viewModelScope.launch {
            when (val res = driveHelper.handleAuthorizationResultIntent(data)) {
                is DriveAuthResult.Authorized -> onDriveAuthorized(res)
                is DriveAuthResult.NeedsUserConsent -> {
                    _driveConsentIntent.tryEmit(res.pendingIntent)
                }

                is DriveAuthResult.Error -> {
                    _uiState.update {
                        it.copy(
                            driveState = it.driveState.copy(
                                isSigningIn = false,
                                errorMessage = res.message,
                                isUnregisteredConsoleError = res.isUnregisteredConsole,
                            ),
                        )
                    }
                    addLog(LogLevel.WARNING, res.message)
                }
            }
        }
    }

    private suspend fun attemptSilentDriveRestore() {
        when (val res = driveHelper.requestAuthorization()) {
            is DriveAuthResult.Authorized -> onDriveAuthorized(res)
            else -> Unit // Chờ người dùng chủ động nhấn Đăng nhập nếu cần cấp quyền lại
        }
    }

    private suspend fun onDriveAuthorized(res: DriveAuthResult.Authorized) {
        val email = res.email ?: _uiState.value.driveState.email ?: "Tài khoản Google đã kết nối"
        prefsRepo.saveDriveEmail(email)
        _uiState.update { state ->
            state.copy(
                driveState = state.driveState.copy(
                    isSignedIn = true,
                    isSigningIn = false,
                    email = email,
                    displayName = res.displayName,
                    isUnregisteredConsoleError = false,
                    errorMessage = null,
                ),
            )
        }
        addLog(LogLevel.SUCCESS, "Đã kết nối Google Drive ($email).")
        refreshDriveFolders()
    }

    fun signOutGoogleDrive() {
        driveHelper.clearSession()
        viewModelScope.launch {
            prefsRepo.saveDriveEmail(null)
            _uiState.update { state ->
                state.copy(
                    driveState = state.driveState.copy(
                        isSignedIn = false,
                        isSigningIn = false,
                        email = null,
                        displayName = null,
                        availableFolders = emptyList(),
                        isUnregisteredConsoleError = false,
                        errorMessage = null,
                    ),
                )
            }
            addLog(LogLevel.INFO, "Đã đăng xuất Google Drive.")
        }
    }

    fun refreshDriveFolders() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(driveState = it.driveState.copy(isLoadingFolders = true, errorMessage = null))
            }
            val result = driveHelper.listFolders()
            result.fold(
                onSuccess = { folders ->
                    _uiState.update { state ->
                        state.copy(
                            driveState = state.driveState.copy(
                                availableFolders = folders,
                                isLoadingFolders = false,
                            ),
                        )
                    }
                },
                onFailure = { ex ->
                    _uiState.update { state ->
                        state.copy(
                            driveState = state.driveState.copy(
                                isLoadingFolders = false,
                                errorMessage = ex.localizedMessage,
                            ),
                        )
                    }
                    addLog(LogLevel.ERROR, "Không tải được danh sách thư mục Drive: ${ex.localizedMessage}")
                },
            )
        }
    }

    fun selectDriveFolder(folder: DriveFolder) {
        viewModelScope.launch {
            prefsRepo.saveSelectedDriveFolder(folder)
            _uiState.update { state ->
                state.copy(driveState = state.driveState.copy(selectedFolder = folder))
            }
            addLog(LogLevel.INFO, "Đã chọn thư mục đích Drive: ${folder.name}")
        }
    }

    fun createAndSelectDriveFolder(folderName: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(driveState = it.driveState.copy(isLoadingFolders = true, errorMessage = null))
            }
            val result = driveHelper.createFolder(folderName)
            result.fold(
                onSuccess = { created ->
                    prefsRepo.saveSelectedDriveFolder(created)
                    _uiState.update { state ->
                        state.copy(
                            driveState = state.driveState.copy(
                                selectedFolder = created,
                                availableFolders = listOf(created) + state.driveState.availableFolders,
                                isLoadingFolders = false,
                            ),
                        )
                    }
                    addLog(LogLevel.SUCCESS, "Đã tạo & chọn thư mục Drive: ${created.name}")
                },
                onFailure = { ex ->
                    _uiState.update { state ->
                        state.copy(
                            driveState = state.driveState.copy(
                                isLoadingFolders = false,
                                errorMessage = ex.localizedMessage,
                            ),
                        )
                    }
                    addLog(LogLevel.ERROR, "Tạo thư mục thất bại: ${ex.localizedMessage}")
                },
            )
        }
    }

    // --- Queue & Test Photo Injection (Zero-permission Photo Picker) ---

    private fun enqueueIncomingFile(file: File) {
        val item = PhotoPipelineItem(
            fileName = file.name,
            sourceFilePath = file.absolutePath,
            fileSizeBytes = file.length(),
            status = PhotoTaskStatus.WaitingInQueue,
        )
        _uiState.update { state ->
            state.copy(queueItems = (listOf(item) + state.queueItems).take(50))
        }
        sequentialPipelineChannel.trySend(item.id)
    }

    /**
     * Cho phép nhiếp ảnh gia nạp nhanh 1 ảnh từ Android Photo Picker vào đúng thư mục FTP incoming
     * để kiểm thử toàn bộ luồng đếm ngược -> Retouch (ML Kit + OpenCV) -> Upload Drive -> Auto-Delete.
     */
    fun enqueueTestPhotoFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val incomingDir = FtpForegroundService.getFtpIncomingDir(appContext)
                val displayName = resolveDisplayName(uri) ?: "TEST_A7IV_${System.currentTimeMillis()}.JPG"
                val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val destFile = File(incomingDir, safeName)

                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalStateException("Không thể đọc dữ liệu ảnh đã chọn.")

                withContext(Dispatchers.Main) {
                    addLog(LogLevel.INFO, "Nạp ảnh thử nghiệm vào hàng đợi FTP: ${destFile.name}")
                }
                enqueueIncomingFile(destFile)
            }.onFailure { ex ->
                addLog(LogLevel.ERROR, "Không thể nạp ảnh thử nghiệm: ${ex.localizedMessage}")
            }
        }
    }

    fun retryFailedItem(itemId: String) {
        val item = _uiState.value.queueItems.find { it.id == itemId } ?: return
        if (item.status !is PhotoTaskStatus.Failed) return
        updateItemStatus(itemId, PhotoTaskStatus.WaitingInQueue)
        addLog(LogLevel.INFO, "[${item.fileName}] Đưa lại vào hàng đợi xử lý...")
        sequentialPipelineChannel.trySend(itemId)
    }

    fun clearCompletedItems() {
        _uiState.update { state ->
            state.copy(
                queueItems = state.queueItems.filterNot { it.status is PhotoTaskStatus.CompletedAndDeleted },
            )
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun updateItemStatus(itemId: String, status: PhotoTaskStatus) {
        _uiState.update { state ->
            state.copy(
                queueItems = state.queueItems.map { item ->
                    if (item.id == itemId) item.copy(status = status) else item
                },
            )
        }
    }

    private fun updateItemRetouchedPath(itemId: String, path: String) {
        _uiState.update { state ->
            state.copy(
                queueItems = state.queueItems.map { item ->
                    if (item.id == itemId) item.copy(retouchedFilePath = path) else item
                },
            )
        }
    }

    private fun markItemFailed(itemId: String, reason: String, canRetry: Boolean) {
        val name = _uiState.value.queueItems.find { it.id == itemId }?.fileName ?: "Ảnh"
        updateItemStatus(itemId, PhotoTaskStatus.Failed(reason = reason, canRetry = canRetry))
        _uiState.update { it.copy(failedCount = it.failedCount + 1) }
        addLog(LogLevel.ERROR, "[$name] $reason")
    }

    private fun addLog(level: LogLevel, message: String) {
        val entry = PipelineLogEntry(
            timestamp = timeFormatter.format(Date()),
            level = level,
            message = message,
        )
        _uiState.update { state ->
            state.copy(logs = (listOf(entry) + state.logs).take(100))
        }
    }

    override fun onCleared() {
        super.onCleared()
        sequentialPipelineChannel.close()
        retouchProcessor.close()
    }
}
