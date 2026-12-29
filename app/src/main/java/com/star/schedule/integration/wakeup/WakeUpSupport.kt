package com.star.schedule.integration.wakeup

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

enum class WakeUpProxyState {
    /** 未安装 com.suda.yzune.wakeupschedule。 */
    NotInstalled,

    /** 已安装与当前应用同签名的模拟辅助程序，且导出 Provider 可用。 */
    Installed,

    /** 已安装 com.suda.yzune.wakeupschedule，但签名与当前应用不一致（通常是原版 WakeUp 课程表）。 */
    SignatureMismatch,
}

object WakeUpSupport {
    const val PROXY_PACKAGE = "com.suda.yzune.wakeupschedule"
    const val PROXY_AUTHORITY = "$PROXY_PACKAGE.provider"

    fun isColorOs(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val brand = Build.BRAND.orEmpty().lowercase()
        if (manufacturer in COLOR_OS_BRANDS || brand in COLOR_OS_BRANDS) return true
        return runCatching {
            val properties = Class.forName("android.os.SystemProperties")
            val get = properties.getMethod("get", String::class.java)
            (get.invoke(null, "ro.build.version.opporom") as? String).orEmpty().isNotBlank()
        }.getOrDefault(false)
    }

    fun inspectProxyState(context: Context): WakeUpProxyState {
        val packageManager = context.packageManager
        val installed = try {
            packageManager.getPackageInfo(
                PROXY_PACKAGE,
                PackageManager.PackageInfoFlags.of(0),
            )
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
        if (!installed) return WakeUpProxyState.NotInstalled
        val signatureMatched = packageManager.checkSignatures(
            context.packageName,
            PROXY_PACKAGE,
        ) == PackageManager.SIGNATURE_MATCH
        if (!signatureMatched) return WakeUpProxyState.SignatureMismatch
        val providerAvailable = packageManager.resolveContentProvider(PROXY_AUTHORITY, 0) != null
        return if (providerAvailable) {
            WakeUpProxyState.Installed
        } else {
            WakeUpProxyState.SignatureMismatch
        }
    }

    fun isProxyInstalled(context: Context): Boolean =
        inspectProxyState(context) == WakeUpProxyState.Installed

    private val COLOR_OS_BRANDS = setOf("oppo", "realme", "oneplus")
}
