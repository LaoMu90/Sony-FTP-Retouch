package com.example.service

import com.example.model.FtpServerState
import com.example.model.LogLevel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

/**
 * Cầu nối reactive giữa FtpForegroundService và MainViewModel.
 * Bộ đệm 256 sự kiện đảm bảo không rớt file khi Sony A7 IV bắn liên thanh (Continuous Shooting).
 */
object FtpEventBus {

    private val _serverState = MutableStateFlow(FtpServerState())
    val serverState: StateFlow<FtpServerState> = _serverState.asStateFlow()

    private val _incomingFiles = MutableSharedFlow<File>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    val incomingFiles: SharedFlow<File> = _incomingFiles.asSharedFlow()

    private val _serviceLogs = MutableSharedFlow<Pair<LogLevel, String>>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val serviceLogs: SharedFlow<Pair<LogLevel, String>> = _serviceLogs.asSharedFlow()

    fun updateServerState(transform: (FtpServerState) -> FtpServerState) {
        _serverState.update(transform)
    }

    fun emitIncomingFile(file: File) {
        _incomingFiles.tryEmit(file)
    }

    fun emitLog(level: LogLevel, message: String) {
        _serviceLogs.tryEmit(level to message)
    }
}
