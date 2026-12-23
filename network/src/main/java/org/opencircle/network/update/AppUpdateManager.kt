package org.opencircle.network.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.opencircle.core.model.AppUpdateInfo
import org.opencircle.core.model.UpdateCheckState
import org.opencircle.core.model.UpdateDownloadState
import org.opencircle.core.update.SemVerComparator
import org.opencircle.storage.prefs.UserPreferencesRepository
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    val assets: List<GitHubAssetDto> = emptyList()
)

@Serializable
internal data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("browser_download_url") val browserDownloadUrl: String = ""
)

@Singleton
class AppUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val preferencesRepository: UserPreferencesRepository
) {
    private val _checkState = MutableStateFlow<UpdateCheckState>(UpdateCheckState.Idle)
    val checkState: StateFlow<UpdateCheckState> = _checkState.asStateFlow()

    private val _downloadState = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val downloadState: StateFlow<UpdateDownloadState> = _downloadState.asStateFlow()

    private val _dismissedTag = MutableStateFlow<String?>(null)
    val dismissedTag: StateFlow<String?> = _dismissedTag.asStateFlow()

    private val updatesDir: File
        get() = File(context.cacheDir, UPDATES_FOLDER_NAME)

    fun installedVersionName(): String {
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: FALLBACK_VERSION
    }

    suspend fun checkForUpdates(force: Boolean = false) {
        _dismissedTag.value = preferencesRepository.getDismissedUpdateVersion()
        val now = System.currentTimeMillis()
        if (!force) {
            if (!preferencesRepository.current().autoCheckUpdates) return
            val lastCheck = preferencesRepository.getLastUpdateCheckMillis()
            if (lastCheck > 0L && (now - lastCheck) < AUTO_CHECK_COOLDOWN_MS && _checkState.value !is UpdateCheckState.Idle) {
                return
            }
            if (lastCheck > 0L && (now - lastCheck) < AUTO_CHECK_COOLDOWN_MS) {
                return
            }
        }

        if (_checkState.value is UpdateCheckState.Checking) return
        _checkState.value = UpdateCheckState.Checking

        val currentVersion = installedVersionName()
        val result = fetchLatestRelease(
            okHttpClient = okHttpClient,
            json = json,
            releaseApiUrl = LATEST_RELEASE_API_URL,
            currentVersion = currentVersion,
            nowMillis = now,
            requireTrustedHost = true
        )

        when (result) {
            is UpdateCheckState.Error -> {
                if (force) {
                    _checkState.value = result
                } else {
                    // Fail silently on automatic background/startup checks
                    _checkState.value = UpdateCheckState.Idle
                }
            }
            else -> {
                preferencesRepository.setLastUpdateCheckMillis(now)
                if (result is UpdateCheckState.UpdateAvailable &&
                    _dismissedTag.value != result.update.tagName &&
                    force
                ) {
                    preferencesRepository.clearDismissedUpdateVersion()
                    _dismissedTag.value = null
                }
                _checkState.value = result
            }
        }
    }

    suspend fun dismissUpdate(tagName: String) {
        preferencesRepository.setDismissedUpdateVersion(tagName)
        _dismissedTag.value = tagName
    }

    fun resetDownloadState() {
        _downloadState.value = UpdateDownloadState.Idle
    }

    fun cleanupCachedApks() {
        runCatching {
            val dir = updatesDir
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    suspend fun downloadUpdate(update: AppUpdateInfo) {
        if (!isTrustedGitHubHttpsUrl(update.apkDownloadUrl)) {
            _downloadState.value = UpdateDownloadState.Failed("Untrusted download URL blocked.")
            return
        }
        val shaUrl = update.sha256AssetUrl
        if (shaUrl != null && !isTrustedGitHubHttpsUrl(shaUrl)) {
            _downloadState.value = UpdateDownloadState.Failed("Untrusted checksum URL blocked.")
            return
        }

        _downloadState.value = UpdateDownloadState.Downloading(0L, update.apkSizeBytes.coerceAtLeast(0L))

        val outcome = withContext(Dispatchers.IO) {
            val dir = updatesDir
            if (!dir.exists() && !dir.mkdirs()) {
                return@withContext UpdateDownloadState.Failed("Could not create update cache folder.")
            }
            dir.listFiles()?.forEach { it.delete() }

            val safeFileName = update.apkName
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .ifBlank { "OpenCircle-${SemVerComparator.normalizeVersion(update.versionName)}.apk" }
                .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }

            val partFile = File(dir, "$safeFileName.part")
            val finalFile = File(dir, safeFileName)

            try {
                val request = Request.Builder()
                    .url(update.apkDownloadUrl)
                    .header("Accept", "application/octet-stream")
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext UpdateDownloadState.Failed(
                            "Download failed (HTTP ${response.code}). Please try again."
                        )
                    }
                    val body = response.body
                        ?: return@withContext UpdateDownloadState.Failed("Empty download response.")

                    val totalBytes = body.contentLength().takeIf { it > 0L } ?: update.apkSizeBytes.coerceAtLeast(0L)
                    var bytesReadTotal = 0L
                    var lastEmitMillis = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                bytesReadTotal += read
                                val t = System.currentTimeMillis()
                                if (t - lastEmitMillis >= 120L || bytesReadTotal == totalBytes) {
                                    lastEmitMillis = t
                                    _downloadState.value = UpdateDownloadState.Downloading(bytesReadTotal, totalBytes)
                                }
                            }
                            output.flush()
                        }
                    }
                }

                var sha256Verified = false
                if (!shaUrl.isNullOrBlank()) {
                    _downloadState.value = UpdateDownloadState.VerifyingChecksum
                    val shaText = runCatching {
                        val shaReq = Request.Builder()
                            .url(shaUrl)
                            .header("Accept", "text/plain")
                            .build()
                        okHttpClient.newCall(shaReq).execute().use { resp ->
                            if (resp.isSuccessful) resp.body?.string() else null
                        }
                    }.getOrNull()

                    val expectedHash = shaText?.let(::extractSha256Hex)
                    if (expectedHash == null) {
                        partFile.delete()
                        return@withContext UpdateDownloadState.Failed(
                            "Could not download SHA-256 checksum to verify the update."
                        )
                    }
                    val actualHash = computeSha256Hex(partFile)
                    if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                        partFile.delete()
                        return@withContext UpdateDownloadState.Failed(
                            "SHA-256 checksum mismatch. The download was aborted for your safety."
                        )
                    }
                    sha256Verified = true
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                UpdateDownloadState.ReadyToInstall(
                    apkFilePath = finalFile.absolutePath,
                    sha256Verified = sha256Verified
                )
            } catch (e: Exception) {
                partFile.delete()
                UpdateDownloadState.Failed(e.localizedMessage ?: "Download failed. Please check your connection.")
            }
        }

        _downloadState.value = outcome
    }

    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )

    fun createInstallApkIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    companion object {
        const val REPO_OWNER = "Zeyrox77"
        const val REPO_NAME = "OpenCircle"
        const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
        const val RELEASES_PAGE_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
        const val AUTO_CHECK_COOLDOWN_MS = 4 * 3600_000L
        private const val UPDATES_FOLDER_NAME = "updates"
        private const val FALLBACK_VERSION = "0.1.9"
        private val SHA256_REGEX = Regex("[0-9a-fA-F]{64}")

        internal fun isTrustedGitHubHttpsUrl(rawUrl: String): Boolean {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase() ?: return false
            return host == "github.com" ||
                host.endsWith(".github.com") ||
                host == "githubusercontent.com" ||
                host.endsWith(".githubusercontent.com")
        }

        internal fun extractSha256Hex(raw: String): String? =
            SHA256_REGEX.find(raw)?.value?.lowercase()

        internal fun computeSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        internal fun parseLatestRelease(
            json: Json,
            bodyText: String,
            currentVersion: String,
            nowMillis: Long,
            requireTrustedHost: Boolean = true
        ): UpdateCheckState {
            val dto = runCatching { json.decodeFromString<GitHubReleaseDto>(bodyText) }.getOrNull()
                ?: return UpdateCheckState.Error("Could not read release information from GitHub.", nowMillis)

            if (dto.draft || dto.prerelease || dto.tagName.isBlank()) {
                return UpdateCheckState.UpToDate(currentVersion, nowMillis)
            }

            val remoteVersion = SemVerComparator.normalizeVersion(dto.tagName)
            if (!SemVerComparator.isNewer(remoteVersion, currentVersion)) {
                return UpdateCheckState.UpToDate(currentVersion, nowMillis)
            }

            val apkAsset = dto.assets.firstOrNull {
                it.name.endsWith(".apk", ignoreCase = true) && it.browserDownloadUrl.isNotBlank()
            } ?: return UpdateCheckState.Error(
                "Release ${dto.tagName} was found, but no APK asset is attached yet.",
                nowMillis
            )

            if (requireTrustedHost && !isTrustedGitHubHttpsUrl(apkAsset.browserDownloadUrl)) {
                return UpdateCheckState.Error("Release asset URL is not from a trusted GitHub host.", nowMillis)
            }

            val shaAsset = dto.assets.firstOrNull {
                it.name.equals("${apkAsset.name}.sha256", ignoreCase = true) ||
                    it.name.endsWith(".sha256", ignoreCase = true)
            }?.takeIf {
                it.browserDownloadUrl.isNotBlank() &&
                    (!requireTrustedHost || isTrustedGitHubHttpsUrl(it.browserDownloadUrl))
            }

            val releaseUrl = dto.htmlUrl
                .takeIf { it.isNotBlank() && (!requireTrustedHost || isTrustedGitHubHttpsUrl(it)) }
                ?: "$RELEASES_PAGE_URL/tag/${dto.tagName}"

            return UpdateCheckState.UpdateAvailable(
                update = AppUpdateInfo(
                    tagName = dto.tagName,
                    versionName = remoteVersion,
                    title = dto.name.ifBlank { "OpenCircle ${dto.tagName}" },
                    releaseNotes = dto.body.trim(),
                    releaseUrl = releaseUrl,
                    publishedAtIso = dto.publishedAt,
                    apkName = apkAsset.name,
                    apkDownloadUrl = apkAsset.browserDownloadUrl,
                    apkSizeBytes = apkAsset.size,
                    sha256AssetUrl = shaAsset?.browserDownloadUrl
                ),
                checkedAtMillis = nowMillis
            )
        }

        internal suspend fun fetchLatestRelease(
            okHttpClient: OkHttpClient,
            json: Json,
            releaseApiUrl: String,
            currentVersion: String,
            nowMillis: Long,
            requireTrustedHost: Boolean = true
        ): UpdateCheckState = withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(releaseApiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    when {
                        response.code == 403 || response.code == 429 ->
                            UpdateCheckState.Error("GitHub rate limit reached. Please try again later.", nowMillis)
                        response.code == 404 ->
                            UpdateCheckState.UpToDate(currentVersion, nowMillis)
                        !response.isSuccessful ->
                            UpdateCheckState.Error("Update check failed (HTTP ${response.code}).", nowMillis)
                        else -> {
                            val body = response.body?.string().orEmpty()
                            if (body.isBlank()) {
                                UpdateCheckState.Error("Empty response from GitHub.", nowMillis)
                            } else {
                                parseLatestRelease(json, body, currentVersion, nowMillis, requireTrustedHost)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                UpdateCheckState.Error("Could not reach GitHub. Check your internet connection.", nowMillis)
            }
        }
    }
}
