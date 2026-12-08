package com.example.drive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import com.example.model.DriveFolder
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed class DriveAuthResult {
    data class Authorized(
        val accessToken: String,
        val email: String?,
        val displayName: String?,
    ) : DriveAuthResult()

    data class NeedsUserConsent(val pendingIntent: PendingIntent) : DriveAuthResult()
    data class Error(
        val message: String,
        val isUnregisteredConsole: Boolean = false,
    ) : DriveAuthResult()
}

sealed class DriveUploadResult {
    data class Success(
        val fileId: String,
        val fileName: String,
        val httpStatusCode: Int,
    ) : DriveUploadResult()

    data class Failure(
        val reason: String,
        val isAuthExpired: Boolean = false,
    ) : DriveUploadResult()
}

@JsonClass(generateAdapter = true)
internal data class DriveFileListResponse(
    @Json(name = "files") val files: List<DriveFileItem> = emptyList(),
)

@JsonClass(generateAdapter = true)
internal data class DriveFileItem(
    @Json(name = "id") val id: String? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "mimeType") val mimeType: String? = null,
)

@JsonClass(generateAdapter = true)
internal data class CreateFolderRequest(
    @Json(name = "name") val name: String,
    @Json(name = "mimeType") val mimeType: String = "application/vnd.google-apps.folder",
)

@JsonClass(generateAdapter = true)
internal data class UploadFileMetadata(
    @Json(name = "name") val name: String,
    @Json(name = "mimeType") val mimeType: String = "image/jpeg",
    @Json(name = "parents") val parents: List<String>? = null,
)

@JsonClass(generateAdapter = true)
internal data class GoogleUserInfoResponse(
    @Json(name = "email") val email: String? = null,
    @Json(name = "name") val name: String? = null,
)

@JsonClass(generateAdapter = true)
internal data class AppsScriptUploadPayload(
    @Json(name = "folderId") val folderId: String,
    @Json(name = "fileName") val fileName: String,
    @Json(name = "mimeType") val mimeType: String = "image/jpeg",
    @Json(name = "base64Data") val base64Data: String,
    @Json(name = "secret") val secret: String = "",
)

@JsonClass(generateAdapter = true)
internal data class AppsScriptUploadResponse(
    @Json(name = "ok") val ok: Boolean = false,
    @Json(name = "fileId") val fileId: String? = null,
    @Json(name = "fileName") val fileName: String? = null,
    @Json(name = "error") val error: String? = null,
)

/**
 * Hỗ trợ 2 chế độ tải ảnh lên Google Drive với xác thực nguyên tử (HTTP 200 OK + fileId):
 * 1. Google Sign-In OAuth2 (Drive REST API v3) — hỗ trợ chọn thư mục, tạo thư mục và dán link thư mục được chia sẻ quyền Editor.
 * 2. Google Apps Script Web App Bridge — dán link thư mục Drive + URL Apps Script để upload không cần đăng ký SHA-1/OAuth Console.
 */
class GoogleDriveHelper(private val context: Context) {

    private val authClient by lazy { Identity.getAuthorizationClient(context) }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val moshi: Moshi by lazy { Moshi.Builder().build() }
    private val fileListAdapter by lazy { moshi.adapter(DriveFileListResponse::class.java) }
    private val fileItemAdapter by lazy { moshi.adapter(DriveFileItem::class.java) }
    private val createFolderAdapter by lazy { moshi.adapter(CreateFolderRequest::class.java) }
    private val uploadMetaAdapter by lazy { moshi.adapter(UploadFileMetadata::class.java) }
    private val userInfoAdapter by lazy { moshi.adapter(GoogleUserInfoResponse::class.java) }
    private val appsScriptPayloadAdapter by lazy { moshi.adapter(AppsScriptUploadPayload::class.java) }
    private val appsScriptResponseAdapter by lazy { moshi.adapter(AppsScriptUploadResponse::class.java) }

    @Volatile
    private var cachedAccessToken: String? = null

    fun hasActiveToken(): Boolean = !cachedAccessToken.isNullOrBlank()

    fun clearSession() {
        cachedAccessToken = null
    }

    suspend fun requestAuthorization(): DriveAuthResult = withContext(Dispatchers.IO) {
        runCatching {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(
                    listOf(
                        Scope(SCOPE_DRIVE),
                        Scope(SCOPE_EMAIL),
                    ),
                )
                .build()

            val result = authClient.authorize(request).await()
            if (result.hasResolution()) {
                val pendingIntent = result.pendingIntent
                    ?: return@withContext DriveAuthResult.Error("Không nhận được màn hình xác thực Google.")
                DriveAuthResult.NeedsUserConsent(pendingIntent)
            } else {
                val token = result.accessToken
                if (token.isNullOrBlank()) {
                    DriveAuthResult.Error("Google không trả về Access Token hợp lệ.")
                } else {
                    cachedAccessToken = token
                    val profile = fetchUserInfo(token)
                    DriveAuthResult.Authorized(
                        accessToken = token,
                        email = profile?.email,
                        displayName = profile?.name,
                    )
                }
            }
        }.getOrElse { ex ->
            val raw = ex.localizedMessage.orEmpty()
            val isUnregistered = raw.contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true) ||
                raw.contains("10:", ignoreCase = true) ||
                raw.contains("DEVELOPER_ERROR", ignoreCase = true)
            if (isUnregistered) {
                DriveAuthResult.Error(
                    message = "Lỗi UNREGISTERED_ON_API_CONSOLE: Package & SHA-1 của APK chưa được đăng ký Android OAuth Client trên Google Cloud Console. Bạn có thể đăng ký SHA-1 bên dưới hoặc chuyển sang tab \"Apps Script\" để dán link thư mục dùng ngay.",
                    isUnregisteredConsole = true,
                )
            } else {
                DriveAuthResult.Error(
                    message = raw.ifBlank { "Không thể kết nối Google Identity Services trên thiết bị này." },
                )
            }
        }
    }

    suspend fun handleAuthorizationResultIntent(intent: Intent?): DriveAuthResult =
        withContext(Dispatchers.IO) {
            if (intent == null) {
                return@withContext DriveAuthResult.Error("Người dùng đã hủy đăng nhập Google.")
            }
            runCatching {
                val result = authClient.getAuthorizationResultFromIntent(intent)
                val token = result.accessToken
                if (token.isNullOrBlank()) {
                    DriveAuthResult.Error("Không thể lấy Access Token sau khi xác nhận.")
                } else {
                    cachedAccessToken = token
                    val profile = fetchUserInfo(token)
                    DriveAuthResult.Authorized(
                        accessToken = token,
                        email = profile?.email,
                        displayName = profile?.name,
                    )
                }
            }.getOrElse { ex ->
                val raw = ex.localizedMessage.orEmpty()
                val isUnregistered = raw.contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true)
                DriveAuthResult.Error(
                    message = if (isUnregistered) {
                        "Lỗi UNREGISTERED_ON_API_CONSOLE: Cần thêm Android OAuth Client với Package & SHA-1 bên dưới, hoặc dùng tab \"Apps Script\"."
                    } else {
                        raw.ifBlank { "Xác thực Google Drive thất bại." }
                    },
                    isUnregisteredConsole = isUnregistered,
                )
            }
        }

    suspend fun listFolders(): Result<List<DriveFolder>> = withContext(Dispatchers.IO) {
        val token = cachedAccessToken
            ?: return@withContext Result.failure(IllegalStateException("Chưa đăng nhập Google Drive."))

        runCatching {
            val url = DRIVE_FILES_ENDPOINT.toHttpUrl().newBuilder()
                .addQueryParameter(
                    "q",
                    "mimeType='application/vnd.google-apps.folder' and trashed=false",
                )
                .addQueryParameter("fields", "files(id,name)")
                .addQueryParameter("orderBy", "modifiedTime desc")
                .addQueryParameter("pageSize", "50")
                .addQueryParameter("includeItemsFromAllDrives", "true")
                .addQueryParameter("supportsAllDrives", "true")
                .build()

            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    cachedAccessToken = null
                    throw IllegalStateException("Phiên Google Drive đã hết hạn. Vui lòng đăng nhập lại.")
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException("Lỗi Drive API (HTTP ${response.code})")
                }
                val body = response.body?.string().orEmpty()
                val parsed = fileListAdapter.fromJson(body)
                parsed?.files
                    ?.mapNotNull { item ->
                        val id = item.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val name = item.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        DriveFolder(id = id, name = name)
                    }
                    .orEmpty()
            }
        }
    }

    /**
     * Xác minh thư mục Google Drive từ link hoặc Folder ID đã dán (hỗ trợ cả thư mục được chia sẻ quyền Editor).
     */
    suspend fun verifyFolderById(folderId: String): Result<DriveFolder> = withContext(Dispatchers.IO) {
        val token = cachedAccessToken
            ?: return@withContext Result.failure(IllegalStateException("Chưa đăng nhập Google Drive."))
        if (!FOLDER_ID_REGEX.matches(folderId)) {
            return@withContext Result.failure(IllegalArgumentException("Folder ID không hợp lệ."))
        }

        runCatching {
            val url = DRIVE_FILES_ENDPOINT.toHttpUrl().newBuilder()
                .addPathSegment(folderId)
                .addQueryParameter("fields", "id,name,mimeType")
                .addQueryParameter("supportsAllDrives", "true")
                .build()

            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    cachedAccessToken = null
                    throw IllegalStateException("Phiên Google Drive đã hết hạn. Vui lòng đăng nhập lại.")
                }
                if (response.code == 404 || response.code == 403) {
                    throw IllegalStateException("Tài khoản này chưa có quyền truy cập thư mục (HTTP ${response.code}). Hãy kiểm tra quyền chia sẻ Editor.")
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException("Không xác minh được thư mục (HTTP ${response.code}).")
                }
                val body = response.body?.string().orEmpty()
                val item = fileItemAdapter.fromJson(body)
                if (item?.mimeType != "application/vnd.google-apps.folder") {
                    throw IllegalStateException("Link đã dán không phải là một thư mục Google Drive.")
                }
                val id = item.id?.takeIf { it.isNotBlank() } ?: folderId
                val name = item.name?.takeIf { it.isNotBlank() } ?: "Thư mục chia sẻ ($folderId)"
                DriveFolder(id = id, name = name)
            }
        }
    }

    suspend fun createFolder(folderName: String): Result<DriveFolder> = withContext(Dispatchers.IO) {
        val token = cachedAccessToken
            ?: return@withContext Result.failure(IllegalStateException("Chưa đăng nhập Google Drive."))
        val sanitizedName = folderName.trim()
        if (sanitizedName.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Tên thư mục không được để trống."))
        }

        runCatching {
            val url = DRIVE_FILES_ENDPOINT.toHttpUrl().newBuilder()
                .addQueryParameter("fields", "id,name")
                .build()

            val jsonBody = createFolderAdapter.toJson(CreateFolderRequest(name = sanitizedName))
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    cachedAccessToken = null
                    throw IllegalStateException("Phiên Google Drive đã hết hạn. Vui lòng đăng nhập lại.")
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException("Không thể tạo thư mục (HTTP ${response.code})")
                }
                val body = response.body?.string().orEmpty()
                val item = fileItemAdapter.fromJson(body)
                val id = item?.id?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Drive API không trả về folderId hợp lệ.")
                DriveFolder(id = id, name = item.name ?: sanitizedName)
            }
        }
    }

    /**
     * Upload file JPG đã retouch lên Google Drive REST API v3 (hỗ trợ cả Shared Folder / Shared Drive).
     * CHỈ trả về [DriveUploadResult.Success] khi HTTP == 200 OK và có `fileId` hợp lệ.
     */
    suspend fun uploadJpegFile(
        jpegFile: File,
        uploadFileName: String,
        destinationFolderId: String?,
    ): DriveUploadResult = withContext(Dispatchers.IO) {
        val token = cachedAccessToken
            ?: return@withContext DriveUploadResult.Failure(
                reason = "Chưa đăng nhập Google Drive",
                isAuthExpired = true,
            )

        if (!jpegFile.exists() || jpegFile.length() <= 0L) {
            return@withContext DriveUploadResult.Failure("File ảnh cần tải lên không tồn tại hoặc rỗng.")
        }

        runCatching {
            val url = DRIVE_UPLOAD_ENDPOINT.toHttpUrl().newBuilder()
                .addQueryParameter("uploadType", "multipart")
                .addQueryParameter("fields", "id,name")
                .addQueryParameter("supportsAllDrives", "true")
                .build()

            val metadata = UploadFileMetadata(
                name = uploadFileName,
                mimeType = "image/jpeg",
                parents = destinationFolderId?.takeIf { it.isNotBlank() }?.let { listOf(it) },
            )
            val metadataJson = uploadMetaAdapter.toJson(metadata)

            val multipartBody = MultipartBody.Builder()
                .setType("multipart/related".toMediaType())
                .addPart(metadataJson.toRequestBody(JSON_MEDIA_TYPE))
                .addPart(jpegFile.asRequestBody(JPEG_MEDIA_TYPE))
                .build()

            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .post(multipartBody)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val statusCode = response.code
                if (statusCode == 401) {
                    cachedAccessToken = null
                    return@withContext DriveUploadResult.Failure(
                        reason = "Phiên đăng nhập Google Drive hết hạn (HTTP 401).",
                        isAuthExpired = true,
                    )
                }
                if (statusCode != 200) {
                    return@withContext DriveUploadResult.Failure(
                        reason = "Google Drive từ chối tải lên (HTTP $statusCode).",
                    )
                }

                val responseBody = response.body?.string().orEmpty()
                val parsed = fileItemAdapter.fromJson(responseBody)
                val verifiedFileId = parsed?.id?.takeIf { it.isNotBlank() }
                if (verifiedFileId == null) {
                    return@withContext DriveUploadResult.Failure(
                        reason = "Phản hồi HTTP 200 nhưng thiếu fileId xác thực từ Google Drive.",
                    )
                }

                DriveUploadResult.Success(
                    fileId = verifiedFileId,
                    fileName = parsed.name ?: uploadFileName,
                    httpStatusCode = statusCode,
                )
            }
        }.getOrElse { ex ->
            DriveUploadResult.Failure(
                reason = ex.localizedMessage ?: "Lỗi kết nối mạng khi tải ảnh lên Google Drive.",
            )
        }
    }

    /**
     * Chế độ cầu nối Apps Script Web App: không cần đăng ký SHA-1/OAuth Console trên Android.
     * Chỉ chấp nhận HTTPS host `script.google.com` và xác nhận HTTP 200 OK + `{ ok: true, fileId }` trước khi xóa file tạm.
     */
    suspend fun uploadViaAppsScript(
        scriptUrl: String,
        secret: String,
        jpegFile: File,
        uploadFileName: String,
        folderId: String,
    ): DriveUploadResult = withContext(Dispatchers.IO) {
        val parsedUrl = scriptUrl.trim().toHttpUrlOrNull()
        if (parsedUrl == null || parsedUrl.scheme != "https" ||
            parsedUrl.host.lowercase() != "script.google.com"
        ) {
            return@withContext DriveUploadResult.Failure(
                reason = "URL Apps Script không hợp lệ. Phải bắt đầu bằng https://script.google.com/macros/s/...",
            )
        }

        if (!FOLDER_ID_REGEX.matches(folderId)) {
            return@withContext DriveUploadResult.Failure(
                reason = "Link thư mục Google Drive không hợp lệ.",
            )
        }

        if (!jpegFile.exists() || jpegFile.length() <= 0L) {
            return@withContext DriveUploadResult.Failure("File ảnh cần tải lên không tồn tại hoặc rỗng.")
        }

        runCatching {
            val bytes = jpegFile.readBytes()
            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val payload = AppsScriptUploadPayload(
                folderId = folderId,
                fileName = uploadFileName,
                mimeType = "image/jpeg",
                base64Data = encoded,
                secret = secret.trim(),
            )
            val json = appsScriptPayloadAdapter.toJson(payload)

            val request = Request.Builder()
                .url(parsedUrl)
                .post(json.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val statusCode = response.code
                val body = response.body?.string().orEmpty()
                if (statusCode != 200) {
                    return@withContext DriveUploadResult.Failure(
                        reason = "Apps Script trả về lỗi HTTP $statusCode.",
                    )
                }
                val parsed = runCatching { appsScriptResponseAdapter.fromJson(body) }.getOrNull()
                if (parsed == null) {
                    return@withContext DriveUploadResult.Failure(
                        reason = "Apps Script không trả về JSON hợp lệ (Kiểm tra quyền Deploy: Who has access = Anyone).",
                    )
                }
                if (!parsed.ok || parsed.fileId.isNullOrBlank()) {
                    return@withContext DriveUploadResult.Failure(
                        reason = parsed.error ?: "Apps Script không xác nhận được fileId.",
                    )
                }
                DriveUploadResult.Success(
                    fileId = parsed.fileId,
                    fileName = parsed.fileName ?: uploadFileName,
                    httpStatusCode = statusCode,
                )
            }
        }.getOrElse { ex ->
            DriveUploadResult.Failure(
                reason = ex.localizedMessage ?: "Lỗi mạng khi gửi ảnh tới Apps Script Web App.",
            )
        }
    }

    private fun fetchUserInfo(accessToken: String): GoogleUserInfoResponse? {
        return runCatching {
            val request = Request.Builder()
                .url(USERINFO_ENDPOINT)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                userInfoAdapter.fromJson(body)
            }
        }.getOrNull()
    }

    companion object {
        private const val SCOPE_DRIVE = "https://www.googleapis.com/auth/drive"
        private const val SCOPE_EMAIL = "https://www.googleapis.com/auth/userinfo.email"
        private const val DRIVE_FILES_ENDPOINT = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD_ENDPOINT = "https://www.googleapis.com/upload/drive/v3/files"
        private const val USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v3/userinfo"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val JPEG_MEDIA_TYPE = "image/jpeg".toMediaType()

        private val FOLDER_ID_REGEX = Regex("^[a-zA-Z0-9_-]{10,100}$")
        private val FOLDERS_URL_REGEX = Regex("/folders/([a-zA-Z0-9_-]{10,100})")
        private val QUERY_ID_REGEX = Regex("[?&]id=([a-zA-Z0-9_-]{10,100})")

        /**
         * Tách chính xác Google Drive Folder ID từ mọi dạng đường link chia sẻ hoặc ID nhập trực tiếp.
         */
        fun extractDriveFolderId(rawInput: String): String? {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return null
            FOLDERS_URL_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            QUERY_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            return trimmed.takeIf { FOLDER_ID_REGEX.matches(it) }
        }

        fun isValidAppsScriptUrl(rawUrl: String): Boolean {
            val url = rawUrl.trim().toHttpUrlOrNull() ?: return false
            return url.scheme == "https" && url.host.lowercase() == "script.google.com"
        }

        /**
         * Đọc tự động chữ ký SHA-1 của APK hiện tại để hỗ trợ đăng ký Android OAuth Client.
         */
        @Suppress("DEPRECATION")
        fun getAppSigningSha1(context: Context): String {
            return runCatching {
                val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val info = context.packageManager.getPackageInfo(
                        context.packageName,
                        PackageManager.GET_SIGNING_CERTIFICATES,
                    )
                    info.signingInfo?.apkContentsSigners
                } else {
                    val info = context.packageManager.getPackageInfo(
                        context.packageName,
                        PackageManager.GET_SIGNATURES,
                    )
                    info.signatures
                }
                val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return ""
                val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
                digest.joinToString(":") { "%02X".format(it) }
            }.getOrDefault("")
        }

        const val APPS_SCRIPT_TEMPLATE_CODE: String = """function doPost(e) {
  try {
    var payload = JSON.parse(e.postData.contents);
    // Đổi mã bí mật giống với ô "Mã bảo mật" trong app (để trống nếu không dùng)
    var EXPECTED_SECRET = "";
    if (EXPECTED_SECRET && payload.secret !== EXPECTED_SECRET) {
      return jsonOut({ ok: false, error: "Sai mã bảo mật (secret)." });
    }
    var folder = DriveApp.getFolderById(payload.folderId);
    var bytes = Utilities.base64Decode(payload.base64Data);
    var blob = Utilities.newBlob(bytes, payload.mimeType || "image/jpeg", payload.fileName);
    var file = folder.createFile(blob);
    return jsonOut({ ok: true, fileId: file.getId(), fileName: file.getName() });
  } catch (err) {
    return jsonOut({ ok: false, error: String(err) });
  }
}

function jsonOut(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}"""
    }
}
