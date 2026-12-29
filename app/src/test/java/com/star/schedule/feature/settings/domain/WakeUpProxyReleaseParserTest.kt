package com.star.schedule.feature.settings.domain

import com.star.schedule.feature.update.domain.UpdateChannel
import com.star.schedule.feature.update.domain.UpdatePackageFacts
import com.star.schedule.integration.wakeup.WakeUpSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WakeUpProxyReleaseParserTest {

    @Test
    fun candidateReleaseUrls_snapshotPrefersSnapshotThenLatest() {
        val urls = WakeUpProxyReleaseParser.candidateReleaseUrls(
            channel = UpdateChannel.Snapshot,
            versionName = "1.2.0-snapshot.b04f4a9",
        )
        assertEquals(
            listOf(
                "${WakeUpProxyReleaseParser.API_ROOT}/releases/tags/snapshot",
                "${WakeUpProxyReleaseParser.API_ROOT}/releases/latest",
            ),
            urls,
        )
    }

    @Test
    fun candidateReleaseUrls_stableChecksExactTagThenLatestThenSnapshot() {
        val urls = WakeUpProxyReleaseParser.candidateReleaseUrls(
            channel = UpdateChannel.Stable,
            versionName = "1.2.0",
        )
        assertEquals(
            listOf(
                "${WakeUpProxyReleaseParser.API_ROOT}/releases/tags/v1.2.0",
                "${WakeUpProxyReleaseParser.API_ROOT}/releases/latest",
                "${WakeUpProxyReleaseParser.API_ROOT}/releases/tags/snapshot",
            ),
            urls,
        )
    }

    @Test
    fun parseProxyAssetFromRelease_extractsWakeUpProxyApkAndIgnoresMainApk() {
        val json = """
            {
              "tag_name": "snapshot",
              "draft": false,
              "html_url": "https://github.com/lightStarrr/starSchedule/releases/tag/snapshot",
              "assets": [
                {
                  "name": "starSchedule-snapshot-b04f4a9.apk",
                  "size": 12345678,
                  "browser_download_url": "https://github.com/lightStarrr/starSchedule/releases/download/snapshot/starSchedule-snapshot-b04f4a9.apk"
                },
                {
                  "name": "wakeup-proxy-snapshot-b04f4a9.apk",
                  "size": 52400,
                  "browser_download_url": "https://github.com/lightStarrr/starSchedule/releases/download/snapshot/wakeup-proxy-snapshot-b04f4a9.apk"
                }
              ]
            }
        """.trimIndent()

        val asset = WakeUpProxyReleaseParser.parseProxyAssetFromRelease(json)
        assertNotNull(asset)
        assertEquals("snapshot", asset!!.tag)
        assertEquals("wakeup-proxy-snapshot-b04f4a9.apk", asset.fileName)
        assertEquals(52400L, asset.sizeBytes)
        assertEquals(
            "https://github.com/lightStarrr/starSchedule/releases/download/snapshot/wakeup-proxy-snapshot-b04f4a9.apk",
            asset.downloadUrl,
        )
        assertEquals(
            "https://github.com/lightStarrr/starSchedule/releases/tag/snapshot",
            asset.releasePageUrl,
        )
    }

    @Test
    fun parseProxyAssetFromRelease_rejectsDraftAndUntrustedUrls() {
        val draftJson = """
            {
              "tag_name": "v1.2.0",
              "draft": true,
              "html_url": "https://github.com/lightStarrr/starSchedule/releases/tag/v1.2.0",
              "assets": [
                {
                  "name": "wakeup-proxy-v1.2.0.apk",
                  "size": 52400,
                  "browser_download_url": "https://github.com/lightStarrr/starSchedule/releases/download/v1.2.0/wakeup-proxy-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(WakeUpProxyReleaseParser.parseProxyAssetFromRelease(draftJson))

        val spoofedUrlJson = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "html_url": "https://github.com/lightStarrr/starSchedule/releases/tag/v1.2.0",
              "assets": [
                {
                  "name": "wakeup-proxy-v1.2.0.apk",
                  "size": 52400,
                  "browser_download_url": "https://evil.example/wakeup-proxy-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(WakeUpProxyReleaseParser.parseProxyAssetFromRelease(spoofedUrlJson))
    }

    @Test
    fun validateDownloadedProxyPackage_enforcesPackageNameAndMatchingSigner() {
        val appFacts = UpdatePackageFacts(
            packageName = "com.star.schedule",
            versionName = "1.2.0",
            versionCode = 120L,
            signerSha256 = setOf("abc123"),
        )
        val validProxy = UpdatePackageFacts(
            packageName = WakeUpSupport.PROXY_PACKAGE,
            versionName = "99.99.99",
            versionCode = 999999L,
            signerSha256 = setOf("abc123"),
        )
        assertNull(
            WakeUpProxyReleaseParser.validateDownloadedProxyPackage(validProxy, appFacts),
        )

        val wrongPackage = validProxy.copy(packageName = "com.example.other")
        assertEquals(
            WakeUpProxyDownloadFailure.InvalidPackage,
            WakeUpProxyReleaseParser.validateDownloadedProxyPackage(wrongPackage, appFacts),
        )

        val mismatchedSigner = validProxy.copy(signerSha256 = setOf("different"))
        assertEquals(
            WakeUpProxyDownloadFailure.SignatureMismatchWithApp,
            WakeUpProxyReleaseParser.validateDownloadedProxyPackage(mismatchedSigner, appFacts),
        )
    }
}
