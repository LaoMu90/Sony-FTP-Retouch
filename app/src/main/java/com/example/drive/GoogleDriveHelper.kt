package com.example.drive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

sealed class DriveAuthResult {
    data class Authorized(
        val accessToken: String,
        val email: String?,
        val displayName: String?,
    ) : DriveAuthResult()

    data class NeedsUserConsent(val pendingIntent: PendingIntent) : DriveAuthResult()
    data class Error(val message: String) : DriveAuthResult()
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

/**
 * Xử lý OAuth2 Google Identity Services (AuthorizationClient) và Google Drive REST API v3:
 * - Đăng nhập & xin quyền Drive API (https://www.googleapis.com/auth/drive)
 * - Liệt kê & tạo thư mục đích trực tiếp trên Google Drive
 * - Tải ảnh JPG bằng multipart/related streaming (không tốn RAM)
 * - Chỉ xác nhận thành công khi HTTP 200 OK và JSON trả về có fileId hợp lệ để kích hoạt xóa file cục bộ.
 */
class GoogleDriveHelper(private val context: Context) {

    private val authClient by lazy { Identity.getAuthorizationClient(context) }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val moshi: Moshi by lazy { Moshi.Builder().build() }
    private val fileListAdapter by lazy { moshi.adapter(DriveFileListResponse::class.java) }
    private val fileItemAdapter by lazy { moshi.adapter(DriveFileItem::class.java) }
    private val createFolderAdapter by lazy { moshi.adapter(CreateFolderRequest::class.java) }
    private val uploadMetaAdapter by lazy { moshi.adapter(UploadFileMetadata::class.java) }
    private val userInfoAdapter by lazy { moshi.adapter(GoogleUserInfoResponse::class.java) }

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
            DriveAuthResult.Error(
                ex.localizedMessage ?: "Không thể kết nối Google Identity Services trên thiết bị này.",
            )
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
                DriveAuthResult.Error(ex.localizedMessage ?: "Xác thực Google Drive thất bại.")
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
     * Upload file JPG đã retouch lên Google Drive REST API v3 (multipart/related).
     * CHỈ trả về [DriveUploadResult.Success] khi HTTP == 200 OK và JSON phản hồi có trường `id` (fileId) khác rỗng.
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
    }
}
