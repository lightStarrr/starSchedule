package com.star.schedule.feature.settings.data

import com.star.schedule.feature.settings.domain.WakeUpProxyAsset
import com.star.schedule.feature.settings.domain.WakeUpProxyDownloadFailure
import com.star.schedule.feature.settings.domain.WakeUpProxyDownloadState
import com.star.schedule.feature.settings.domain.WakeUpProxyInstallerRepository
import com.star.schedule.feature.settings.domain.WakeUpProxyReleaseParser
import com.star.schedule.feature.update.domain.CurrentInstallation
import com.star.schedule.feature.update.domain.UpdatePackageVerifier
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class GitHubWakeUpProxyRepository(
    private val httpClient: OkHttpClient,
    private val verifier: UpdatePackageVerifier,
    private val updatesDirectory: File?,
    private val installed: CurrentInstallation,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : WakeUpProxyInstallerRepository {

    private val state = MutableStateFlow<WakeUpProxyDownloadState>(WakeUpProxyDownloadState.Idle)
    override val downloadState: StateFlow<WakeUpProxyDownloadState> = state.asStateFlow()

    override val fallbackReleasePageUrl: String =
        WakeUpProxyReleaseParser.fallbackReleasePageUrl(installed.channel)

    private val lock = Any()
    private var activeJob: Job? = null

    override fun startDownload() {
        synchronized(lock) {
            if (activeJob?.isActive == true) return
            activeJob = scope.launch(ioDispatcher) {
                runDownloadFlow()
            }
        }
    }

    override fun cancelDownload() {
        val jobToCancel = synchronized(lock) {
            val current = activeJob
            activeJob = null
            current
        }
        jobToCancel?.cancel()
        if (state.value !is WakeUpProxyDownloadState.ReadyToInstall) {
            state.value = WakeUpProxyDownloadState.Idle
        }
    }

    override fun clearDownloadedApk() {
        cancelDownload()
        scope.launch(ioDispatcher) {
            proxyDir()?.listFiles()?.forEach { file ->
                runCatching { file.delete() }
            }
            state.value = WakeUpProxyDownloadState.Idle
        }
    }

    private suspend fun runDownloadFlow() {
        state.value = WakeUpProxyDownloadState.FetchingRelease
        val dir = proxyDir()
        if (dir == null || (!dir.exists() && !dir.mkdirs())) {
            state.value = WakeUpProxyDownloadState.Failed(
                reason = WakeUpProxyDownloadFailure.StorageUnavailable,
                releasePageUrl = fallbackReleasePageUrl,
            )
            return
        }

        val assetResult = fetchProxyAsset()
        val asset = when (assetResult) {
            is AssetFetchResult.Found -> assetResult.asset
            is AssetFetchResult.Failure -> {
                state.value = WakeUpProxyDownloadState.Failed(
                    reason = assetResult.reason,
                    releasePageUrl = fallbackReleasePageUrl,
                )
                return
            }
        }

        val targetFile = File(dir, asset.fileName)
        if (targetFile.isFile && targetFile.length() == asset.sizeBytes) {
            state.value = WakeUpProxyDownloadState.Verifying(asset)
            val existingFailure = verifyApk(targetFile)
            if (existingFailure == null) {
                state.value = WakeUpProxyDownloadState.ReadyToInstall(
                    asset = asset,
                    localPath = targetFile.canonicalPath,
                )
                return
            } else {
                targetFile.delete()
            }
        }

        // 只保留当前这一份待安装文件，避免历史版本残留占用外部下载目录。
        dir.listFiles()?.forEach { file ->
            if (file.name != asset.fileName) {
                runCatching { file.delete() }
            }
        }

        val partFile = File(dir, "${asset.fileName}.part")
        try {
            downloadFile(asset, partFile)
            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                throw IOException("Failed to move downloaded APK into place")
            }
            state.value = WakeUpProxyDownloadState.Verifying(asset)
            val verificationFailure = verifyApk(targetFile)
            if (verificationFailure != null) {
                targetFile.delete()
                state.value = WakeUpProxyDownloadState.Failed(
                    reason = verificationFailure,
                    releasePageUrl = asset.releasePageUrl,
                )
                return
            }
            state.value = WakeUpProxyDownloadState.ReadyToInstall(
                asset = asset,
                localPath = targetFile.canonicalPath,
            )
        } catch (cancelled: CancellationException) {
            runCatching { partFile.delete() }
            state.value = WakeUpProxyDownloadState.Idle
            throw cancelled
        } catch (_: IOException) {
            runCatching { partFile.delete() }
            state.value = WakeUpProxyDownloadState.Failed(
                reason = WakeUpProxyDownloadFailure.Network,
                releasePageUrl = asset.releasePageUrl,
            )
        } catch (_: Exception) {
            runCatching { partFile.delete() }
            state.value = WakeUpProxyDownloadState.Failed(
                reason = WakeUpProxyDownloadFailure.Network,
                releasePageUrl = asset.releasePageUrl,
            )
        } finally {
            synchronized(lock) {
                if (activeJob?.isActive != true) {
                    activeJob = null
                }
            }
        }
    }

    private suspend fun fetchProxyAsset(): AssetFetchResult {
        val urls = WakeUpProxyReleaseParser.candidateReleaseUrls(
            channel = installed.channel,
            versionName = installed.versionName,
        )
        var sawRateLimit = false
        var sawNetworkError = false
        for (url in urls) {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", USER_AGENT)
                .build()
            try {
                execute(request).use { response ->
                    when (response.code) {
                        200 -> {
                            val body = response.body?.string().orEmpty()
                            val parsed = WakeUpProxyReleaseParser.parseProxyAssetFromRelease(body)
                            if (parsed != null) return AssetFetchResult.Found(parsed)
                        }

                        403, 429 -> sawRateLimit = true
                        404, 410 -> Unit
                        else -> sawNetworkError = true
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                sawNetworkError = true
            }
        }
        val reason = when {
            sawRateLimit -> WakeUpProxyDownloadFailure.RateLimited
            sawNetworkError -> WakeUpProxyDownloadFailure.Network
            else -> WakeUpProxyDownloadFailure.AssetUnavailable
        }
        return AssetFetchResult.Failure(reason)
    }

    private suspend fun downloadFile(asset: WakeUpProxyAsset, destination: File) {
        val request = Request.Builder()
            .url(asset.downloadUrl)
            .header("User-Agent", USER_AGENT)
            .build()
        state.value = WakeUpProxyDownloadState.Downloading(
            asset = asset,
            downloadedBytes = 0L,
            totalBytes = asset.sizeBytes,
        )
        execute(request).use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("Empty response body")
            val total = body.contentLength().takeIf { it > 0L } ?: asset.sizeBytes
            var downloaded = 0L
            var lastReported = 0L
            val buffer = ByteArray(16 * 1024)
            withContext(ioDispatcher) {
                body.byteStream().use { input ->
                    FileOutputStream(destination).use { output ->
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (downloaded - lastReported >= PROGRESS_STEP_BYTES || downloaded >= total) {
                                lastReported = downloaded
                                state.value = WakeUpProxyDownloadState.Downloading(
                                    asset = asset,
                                    downloadedBytes = downloaded,
                                    totalBytes = total,
                                )
                            }
                        }
                        if (!isActive) throw CancellationException("Download cancelled")
                        output.flush()
                    }
                }
            }
        }
    }

    private suspend fun verifyApk(file: File): WakeUpProxyDownloadFailure? {
        val downloadedFacts = verifier.packageFacts(file.canonicalPath)
        val installedFacts = verifier.installedPackageFacts()
        return WakeUpProxyReleaseParser.validateDownloadedProxyPackage(
            downloaded = downloadedFacts,
            installedApp = installedFacts,
        )
    }

    private fun proxyDir(): File? = updatesDirectory?.let { File(it, PROXY_SUBDIR) }

    private suspend fun execute(request: Request): Response =
        suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isActive) {
                        continuation.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
        }

    private sealed interface AssetFetchResult {
        data class Found(val asset: WakeUpProxyAsset) : AssetFetchResult
        data class Failure(val reason: WakeUpProxyDownloadFailure) : AssetFetchResult
    }

    private companion object {
        const val PROXY_SUBDIR = "wakeup-proxy"
        const val USER_AGENT = "starSchedule-Android"
        const val PROGRESS_STEP_BYTES = 16 * 1024L
    }
}
