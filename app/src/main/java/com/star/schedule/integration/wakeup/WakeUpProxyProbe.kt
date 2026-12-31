package com.star.schedule.integration.wakeup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

enum class WakeUpSourceAccessStatus {
    Ok,
    PermissionDenied,
    Unreachable,
    Unknown,
}

data class WakeUpProxyProbeReply(
    val isRetry: Boolean,
    val proxyVersion: Int,
    val coldStart: Boolean,
    val sourceStatus: WakeUpSourceAccessStatus,
)

sealed interface WakeUpProxyState {
    /** 正在检测模拟程序状态。 */
    data object Checking : WakeUpProxyState

    /** 未安装 com.suda.yzune.wakeupschedule。 */
    data object NotInstalled : WakeUpProxyState

    /** 正常：模拟程序响应最新版本且权限正常（详情页会同步验证冷启动关联启动）。 */
    data class Normal(
        val proxyVersion: Int,
    ) : WakeUpProxyState

    /** 有更新：已安装模拟程序版本低于预期版本（含未实现 star_probe 的旧版）。 */
    data class UpdateAvailable(
        val installedVersion: Int,
        val expectedVersion: Int,
    ) : WakeUpProxyState

    /** 无法关联启动：已安装模拟辅助程序，但冷启动探测无法拉起。 */
    data class AssociatedLaunchBlocked(
        val proxyVersion: Int? = null,
    ) : WakeUpProxyState

    /** 模拟程序已响应，但反查星课表导出接口被拒（通常为两者签名不一致）。 */
    data class PermissionMismatch(
        val proxyVersion: Int,
    ) : WakeUpProxyState

    /** 已安装不兼容的 WakeUp课程表（通常为原版应用），无法共存。 */
    data object Conflict : WakeUpProxyState

    /** 正常、有更新、无法关联启动三种状态均允许用户正常开关模拟。 */
    val canToggleSimulation: Boolean
        get() = this is Normal || this is UpdateAvailable || this is AssociatedLaunchBlocked

    val isConflict: Boolean
        get() = this is Conflict || this is PermissionMismatch
}

object WakeUpProxyProbeParser {
    const val EXPECTED_PROXY_VERSION = 2
    const val LEGACY_PROXY_VERSION = 1

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(rawJson: String?): WakeUpProxyProbeReply? {
        if (rawJson.isNullOrBlank()) return null
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return null
        val status = root.stringField("status") ?: return null
        val isRetry = when (status) {
            "ok" -> false
            "retry" -> true
            else -> return null
        }
        val proxyVersion = root.intField("proxyVersion")?.takeIf { it > 0 } ?: return null
        val coldStart = root.boolField("coldStart") ?: false
        val sourceStatus = when (root.stringField("sourceStatus")) {
            "ok" -> WakeUpSourceAccessStatus.Ok
            "permission_denied" -> WakeUpSourceAccessStatus.PermissionDenied
            "unreachable" -> WakeUpSourceAccessStatus.Unreachable
            else -> WakeUpSourceAccessStatus.Unknown
        }
        return WakeUpProxyProbeReply(
            isRetry = isRetry,
            proxyVersion = proxyVersion,
            coldStart = coldStart,
            sourceStatus = sourceStatus,
        )
    }

    /**
     * 快速探测状态归约（不主动结束远端进程，适用于设置列表页）。
     */
    fun resolveQuickState(
        packageInstalled: Boolean,
        looksLikeOurProxyPackage: Boolean,
        probeReply: WakeUpProxyProbeReply?,
        legacyHasInitResponded: Boolean,
        expectedVersion: Int = EXPECTED_PROXY_VERSION,
    ): WakeUpProxyState {
        if (!packageInstalled) return WakeUpProxyState.NotInstalled
        if (probeReply != null) {
            return resolveFromReply(probeReply, expectedVersion)
        }
        if (looksLikeOurProxyPackage) {
            return if (legacyHasInitResponded) {
                WakeUpProxyState.UpdateAvailable(
                    installedVersion = LEGACY_PROXY_VERSION,
                    expectedVersion = expectedVersion,
                )
            } else {
                WakeUpProxyState.AssociatedLaunchBlocked()
            }
        }
        return WakeUpProxyState.Conflict
    }

    /**
     * 完整探测流程（适用于「模拟其他课表」详情页）：
     * - 调用冷启动探测：若模拟程序不在运行则直接返回版本号；
     * - 若模拟程序正在运行则返回 retry 并延迟退出，本侧等待后重探以检测关联启动是否放行；
     * - 若退出后被系统拦截无法重新拉起，返回 AssociatedLaunchBlocked。
     */
    suspend fun inspectWithColdStartVerification(
        packageInstalled: Boolean,
        looksLikeOurProxyPackage: Boolean,
        probeCold: suspend () -> WakeUpProxyProbeReply?,
        probeNormal: suspend () -> WakeUpProxyProbeReply?,
        probeLegacyHasInit: suspend () -> Boolean,
        delayMs: suspend (Long) -> Unit,
        expectedVersion: Int = EXPECTED_PROXY_VERSION,
        maxRetries: Int = 2,
        retryDelayMs: Long = 700L,
    ): WakeUpProxyState {
        if (!packageInstalled) return WakeUpProxyState.NotInstalled

        val first = probeCold()
        if (first == null) {
            return resolveQuickState(
                packageInstalled = true,
                looksLikeOurProxyPackage = looksLikeOurProxyPackage,
                probeReply = null,
                legacyHasInitResponded = looksLikeOurProxyPackage && probeLegacyHasInit(),
                expectedVersion = expectedVersion,
            )
        }
        if (!first.isRetry) {
            return resolveFromReply(first, expectedVersion)
        }

        // 模拟程序原本正在运行，已返回 retry 并准备自退出；等待后再次冷启动探测以验证关联启动。
        var lastVersion = first.proxyVersion
        repeat(maxRetries) {
            delayMs(retryDelayMs)
            val next = probeCold()
                ?: return WakeUpProxyState.AssociatedLaunchBlocked(proxyVersion = lastVersion)
            lastVersion = next.proxyVersion
            if (!next.isRetry) {
                return resolveFromReply(next, expectedVersion)
            }
        }

        // 极少数情况下模拟程序持续驻留未能退出，兜底用常规探测确认版本号与权限。
        val fallback = probeNormal()
        return if (fallback != null) {
            resolveFromReply(fallback, expectedVersion)
        } else {
            WakeUpProxyState.AssociatedLaunchBlocked(proxyVersion = lastVersion)
        }
    }

    private fun resolveFromReply(
        reply: WakeUpProxyProbeReply,
        expectedVersion: Int,
    ): WakeUpProxyState {
        if (reply.sourceStatus == WakeUpSourceAccessStatus.PermissionDenied) {
            return WakeUpProxyState.PermissionMismatch(reply.proxyVersion)
        }
        if (reply.proxyVersion < expectedVersion) {
            return WakeUpProxyState.UpdateAvailable(
                installedVersion = reply.proxyVersion,
                expectedVersion = expectedVersion,
            )
        }
        return WakeUpProxyState.Normal(proxyVersion = reply.proxyVersion)
    }

    private fun JsonObject.stringField(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.intField(name: String): Int? =
        (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun JsonObject.boolField(name: String): Boolean? =
        (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
}
