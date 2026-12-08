package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.model.FtpServerConfig
import com.example.model.LogLevel
import com.example.network.NetworkUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.apache.ftpserver.ConnectionConfigFactory
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.ftplet.DefaultFtplet
import org.apache.ftpserver.ftplet.FtpRequest
import org.apache.ftpserver.ftplet.FtpSession
import org.apache.ftpserver.ftplet.FtpletResult
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.ConcurrentLoginPermission
import org.apache.ftpserver.usermanager.impl.TransferRatePermission
import org.apache.ftpserver.usermanager.impl.WritePermission
import java.io.File
import java.util.Locale

class FtpForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var ftpServer: FtpServer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private lateinit var ftpRootDir: File

    override fun onCreate() {
        super.onCreate()
        ftpRootDir = getFtpIncomingDir(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopFtpServer()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                val port = intent?.getIntExtra(EXTRA_PORT, 2121)?.coerceIn(1024, 65535) ?: 2121
                val username = intent?.getStringExtra(EXTRA_USERNAME)?.takeIf { it.isNotBlank() } ?: "sony"
                val password = intent?.getStringExtra(EXTRA_PASSWORD)?.takeIf { it.isNotBlank() } ?: "a7iv2026"

                val ip = NetworkUtils.inspectNetworkStatus(this).ipAddress
                startAsForeground(ip = ip, port = port)
                startFtpServer(FtpServerConfig(port = port, username = username, password = password))
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopFtpServer()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground(ip: String, port: Int) {
        val notification = buildNotification(
            title = "Sony FTP Retouch đang chạy",
            content = "FTP Server sẵn sàng tại $ip:$port • Giữ Wi-Fi hoạt động",
        )
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    }

    private fun startFtpServer(config: FtpServerConfig) {
        serviceScope.launch {
            try {
                stopServerInternal()
                acquireLocks()

                if (!ftpRootDir.exists()) {
                    ftpRootDir.mkdirs()
                }

                val serverFactory = FtpServerFactory()

                // Disable anonymous login for security
                val connectionConfigFactory = ConnectionConfigFactory().apply {
                    isAnonymousLoginEnabled = false
                    maxLogins = 10
                    maxLoginFailures = 5
                }
                serverFactory.connectionConfig = connectionConfigFactory.createConnectionConfig()

                // Configure port & passive socket timeouts for Sony A7 IV Wi-Fi transfer
                val listenerFactory = ListenerFactory().apply {
                    port = config.port
                    idleTimeout = 300
                }
                serverFactory.addListener("default", listenerFactory.createListener())

                // Configure authenticated Sony camera FTP user confined strictly to ftpRootDir
                val user = BaseUser().apply {
                    name = config.username
                    password = config.password
                    homeDirectory = ftpRootDir.absolutePath
                    enabled = true
                    authorities = listOf(
                        WritePermission(),
                        ConcurrentLoginPermission(8, 8),
                        TransferRatePermission(0, 0),
                    )
                }
                serverFactory.userManager.save(user)

                // Register Ftplet to listen to exact file write completion (onUploadEnd)
                serverFactory.ftplets = linkedMapOf(
                    "sonyUploadListener" to SonyUploadFtplet(ftpRootDir),
                )

                val server = serverFactory.createServer()
                server.start()
                ftpServer = server

                FtpEventBus.updateServerState {
                    it.copy(
                        isRunning = true,
                        activePort = config.port,
                        activeUsername = config.username,
                        rootDirectoryPath = ftpRootDir.absolutePath,
                        lastError = null,
                    )
                }
                FtpEventBus.emitLog(
                    LogLevel.SUCCESS,
                    "FTP Server đã bật trên cổng ${config.port} (User: ${config.username})",
                )
            } catch (e: Exception) {
                releaseLocks()
                val msg = e.localizedMessage ?: "Không thể khởi chạy FTP Server trên cổng ${config.port}"
                FtpEventBus.updateServerState {
                    it.copy(
                        isRunning = false,
                        lastError = msg,
                    )
                }
                FtpEventBus.emitLog(LogLevel.ERROR, "Lỗi khởi chạy FTP Server: $msg")
                stopSelf()
            }
        }
    }

    private fun stopFtpServer() {
        stopServerInternal()
        releaseLocks()
        FtpEventBus.updateServerState {
            it.copy(
                isRunning = false,
                activeConnections = 0,
            )
        }
        FtpEventBus.emitLog(LogLevel.INFO, "FTP Server đã dừng.")
    }

    private fun stopServerInternal() {
        runCatching {
            ftpServer?.let { server ->
                if (!server.isStopped) {
                    server.stop()
                }
            }
        }
        ftpServer = null
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock == null) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "SonyFtpRetouch::FtpServerWakeLock",
            ).apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L) // Max 6h continuous session safety timeout
            }
        }
        if (wifiLock == null) {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wifiManager.createWifiLock(lockMode, "SonyFtpRetouch::FtpWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null

        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_desc)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, content: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, FtpForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)
            .addAction(0, "Dừng Server", stopPendingIntent)
            .build()
    }

    /**
     * Lắng nghe sự kiện Apache FtpServer khi máy ảnh Sony A7 IV kết thúc ghi file hoàn chỉnh (onUploadEnd).
     * Đảm bảo file đã đóng hoàn toàn trên ổ đĩa và kiểm tra path confinement chống path traversal.
     */
    private class SonyUploadFtplet(
        private val rootDir: File,
    ) : DefaultFtplet() {

        override fun onConnect(session: FtpSession?): FtpletResult {
            FtpEventBus.updateServerState { it.copy(activeConnections = it.activeConnections + 1) }
            val remoteIp = session?.clientAddress?.address?.hostAddress ?: "unknown"
            FtpEventBus.emitLog(LogLevel.INFO, "Thiết bị kết nối FTP từ $remoteIp")
            return FtpletResult.DEFAULT
        }

        override fun onDisconnect(session: FtpSession?): FtpletResult {
            FtpEventBus.updateServerState {
                it.copy(activeConnections = (it.activeConnections - 1).coerceAtLeast(0))
            }
            return FtpletResult.DEFAULT
        }

        override fun onUploadEnd(session: FtpSession?, request: FtpRequest?): FtpletResult {
            val argument = request?.argument ?: return FtpletResult.DEFAULT
            val resolvedFile = resolveConfinedFile(session, argument) ?: return FtpletResult.DEFAULT

            if (!resolvedFile.exists() || !resolvedFile.isFile || resolvedFile.length() <= 0L) {
                return FtpletResult.DEFAULT
            }

            val ext = resolvedFile.extension.lowercase(Locale.US)
            if (ext !in SUPPORTED_IMAGE_EXTENSIONS) {
                FtpEventBus.emitLog(
                    LogLevel.WARNING,
                    "Bỏ qua file không phải JPG: ${resolvedFile.name}",
                )
                return FtpletResult.DEFAULT
            }

            FtpEventBus.emitLog(
                LogLevel.INFO,
                "Đã nhận xong từ FTP: ${resolvedFile.name} (${formatBytes(resolvedFile.length())})",
            )
            FtpEventBus.emitIncomingFile(resolvedFile)
            return FtpletResult.DEFAULT
        }

        private fun resolveConfinedFile(session: FtpSession?, rawArgument: String): File? {
            return runCatching {
                val rootCanonical = rootDir.canonicalPath
                val workingDir = session?.fileSystemView?.workingDirectory?.absolutePath ?: "/"
                val candidate = if (rawArgument.startsWith("/")) {
                    File(rootDir, rawArgument.trimStart('/'))
                } else {
                    val subDir = workingDir.trimStart('/')
                    if (subDir.isEmpty()) File(rootDir, rawArgument)
                    else File(File(rootDir, subDir), rawArgument)
                }
                val canonical = candidate.canonicalFile
                if (!canonical.path.startsWith(rootCanonical + File.separator)) {
                    FtpEventBus.emitLog(
                        LogLevel.ERROR,
                        "Từ chối đường dẫn không hợp lệ ngoài thư mục FTP.",
                    )
                    null
                } else {
                    canonical
                }
            }.getOrNull()
        }

        private fun formatBytes(bytes: Long): String {
            return when {
                bytes >= 1024 * 1024 -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
                bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
                else -> "$bytes B"
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "sony_ftp_retouch_channel"
        private const val NOTIFICATION_ID = 1007
        private const val ACTION_START = "com.example.service.ACTION_START_FTP"
        private const val ACTION_STOP = "com.example.service.ACTION_STOP_FTP"
        private const val EXTRA_PORT = "extra_port"
        private const val EXTRA_USERNAME = "extra_username"
        private const val EXTRA_PASSWORD = "extra_password"
        private val SUPPORTED_IMAGE_EXTENSIONS = setOf("jpg", "jpeg")

        fun getFtpIncomingDir(context: Context): File {
            return File(context.filesDir, "ftp_incoming").apply { mkdirs() }
        }

        fun getRetouchTempDir(context: Context): File {
            return File(context.cacheDir, "retouch_temp").apply { mkdirs() }
        }

        fun start(context: Context, config: FtpServerConfig) {
            val intent = Intent(context, FtpForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PORT, config.port)
                putExtra(EXTRA_USERNAME, config.username)
                putExtra(EXTRA_PASSWORD, config.password)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FtpForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
