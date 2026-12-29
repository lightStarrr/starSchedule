package com.star.schedule.feature.settings.domain

import com.star.schedule.feature.update.domain.UpdateChannel
import com.star.schedule.feature.update.domain.UpdatePackageFacts
import com.star.schedule.integration.wakeup.WakeUpSupport
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

data class WakeUpProxyAsset(
    val tag: String,
    val fileName: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val releasePageUrl: String,
)

enum class WakeUpProxyDownloadFailure {
    Network,
    RateLimited,
    AssetUnavailable,
    StorageUnavailable,
    InvalidPackage,
    SignatureMismatchWithApp,
}

sealed interface WakeUpProxyDownloadState {
    data object Idle : WakeUpProxyDownloadState

    data object FetchingRelease : WakeUpProxyDownloadState

    data class Downloading(
        val asset: WakeUpProxyAsset,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : WakeUpProxyDownloadState

    data class Verifying(
        val asset: WakeUpProxyAsset,
    ) : WakeUpProxyDownloadState

    data class ReadyToInstall(
        val asset: WakeUpProxyAsset,
        val localPath: String,
    ) : WakeUpProxyDownloadState

    data class Failed(
        val reason: WakeUpProxyDownloadFailure,
        val releasePageUrl: String?,
    ) : WakeUpProxyDownloadState
}

interface WakeUpProxyInstallerRepository {
    val downloadState: StateFlow<WakeUpProxyDownloadState>

    val fallbackReleasePageUrl: String

    fun startDownload()

    fun cancelDownload()

    fun clearDownloadedApk()
}

/**
 * 纯 Kotlin 的 wakeup-proxy 发布资产解析与包校验规则，方便脱离 Android 环境单测。
 */
object WakeUpProxyReleaseParser {
    const val REPO_OWNER = "lightStarrr"
    const val REPO_NAME = "starSchedule"
    const val API_ROOT = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
    const val LATEST_RELEASE_PAGE_URL = "$RELEASES_PAGE_URL/latest"
    const val SNAPSHOT_RELEASE_PAGE_URL = "$RELEASES_PAGE_URL/tag/snapshot"

    private const val PROXY_ASSET_PREFIX = "wakeup-proxy-"
    private const val APK_SUFFIX = ".apk"
    private val STABLE_VERSION_REGEX = Regex("""^\d+\.\d+\.\d+$""")
    private val json = Json { ignoreUnknownKeys = true }

    fun fallbackReleasePageUrl(channel: UpdateChannel): String = when (channel) {
        UpdateChannel.Snapshot -> SNAPSHOT_RELEASE_PAGE_URL
        UpdateChannel.Stable -> LATEST_RELEASE_PAGE_URL
    }

    /**
     * 按当前安装通道确定 Release 查询顺序。
     *
     * 正式版与快照版使用同一把 release 签名密钥，因此当前稳定版尚未附带 proxy 资产时，
     * 允许继续回退到 latest 或 snapshot 以获取同签名辅助程序。
     */
    fun candidateReleaseUrls(
        channel: UpdateChannel,
        versionName: String,
    ): List<String> = when (channel) {
        UpdateChannel.Snapshot -> listOf(
            "$API_ROOT/releases/tags/snapshot",
            "$API_ROOT/releases/latest",
        )

        UpdateChannel.Stable -> buildList {
            val clean = versionName.trim().removePrefix("v")
            if (STABLE_VERSION_REGEX.matches(clean)) {
                add("$API_ROOT/releases/tags/v$clean")
            }
            add("$API_ROOT/releases/latest")
            add("$API_ROOT/releases/tags/snapshot")
        }.distinct()
    }

    fun parseProxyAssetFromRelease(releaseBody: String): WakeUpProxyAsset? {
        val root = runCatching { json.parseToJsonElement(releaseBody).jsonObject }.getOrNull()
            ?: return null
        val draft = root.boolField("draft") ?: return null
        if (draft) return null
        val tag = root.stringField("tag_name")?.takeIf { it.isNotBlank() } ?: return null
        val htmlUrl = root.stringField("html_url") ?: return null
        if (!isValidReleaseHtmlUrl(htmlUrl, tag)) return null

        val assets = (root["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?: return null
        val matched = assets.firstOrNull { asset ->
            val name = asset.stringField("name").orEmpty()
            name.startsWith(PROXY_ASSET_PREFIX) &&
                name.endsWith(APK_SUFFIX) &&
                name.length > PROXY_ASSET_PREFIX.length + APK_SUFFIX.length &&
                !name.contains('/') &&
                !name.contains('\\') &&
                !name.contains("..")
        } ?: return null

        val fileName = matched.stringField("name") ?: return null
        val sizeBytes = matched.longField("size")?.takeIf { it > 0L } ?: return null
        val downloadUrl = matched.stringField("browser_download_url") ?: return null
        if (!isValidAssetDownloadUrl(downloadUrl, tag, fileName)) return null

        return WakeUpProxyAsset(
            tag = tag,
            fileName = fileName,
            sizeBytes = sizeBytes,
            downloadUrl = downloadUrl,
            releasePageUrl = htmlUrl,
        )
    }

    fun validateDownloadedProxyPackage(
        downloaded: UpdatePackageFacts?,
        installedApp: UpdatePackageFacts?,
        expectedProxyPackage: String = WakeUpSupport.PROXY_PACKAGE,
    ): WakeUpProxyDownloadFailure? {
        if (downloaded == null) return WakeUpProxyDownloadFailure.InvalidPackage
        if (downloaded.packageName != expectedProxyPackage) {
            return WakeUpProxyDownloadFailure.InvalidPackage
        }
        if (downloaded.signerSha256.isEmpty()) {
            return WakeUpProxyDownloadFailure.InvalidPackage
        }
        val appSigners = installedApp?.signerSha256
        if (appSigners.isNullOrEmpty() || downloaded.signerSha256 != appSigners) {
            return WakeUpProxyDownloadFailure.SignatureMismatchWithApp
        }
        return null
    }

    private fun isValidReleaseHtmlUrl(url: String, tag: String): Boolean {
        val expected = "$RELEASES_PAGE_URL/tag/$tag"
        return url == expected
    }

    private fun isValidAssetDownloadUrl(url: String, tag: String, fileName: String): Boolean {
        val expected = "$RELEASES_PAGE_URL/download/$tag/$fileName"
        return url == expected
    }

    private fun JsonObject.stringField(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.longField(name: String): Long? =
        (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private fun JsonObject.boolField(name: String): Boolean? =
        (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
}
