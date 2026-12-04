package com.star.schedule.platform.notification

import android.Manifest
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.star.schedule.R

/**
 * 执行依赖通知能力的前置条件检查：通知权限、精确闹钟权限、实况通知开关。
 *
 * 只负责「补齐条件后再执行 [request] 传入的动作」，权限被拒或条件不满足时只提示不执行。
 * 需要注册 ActivityResultLauncher，因此必须在 Activity.onCreate 之前完成实例化（作为字段持有）。
 * 支持通过 [registerAction] 注册带键动作并跨横竖屏旋转自动恢复挂起权限动作与解释弹窗。
 */
class NotificationPermissionGate(private val activity: ComponentActivity) {

    private val registeredActions = LinkedHashMap<String, () -> Unit>()
    private var pendingAction: (() -> Unit)? = null
    private var pendingActionKey: String? = null
    private var showingRationale: Boolean = false
    private var rationaleDialog: AlertDialog? = null
    private var suppressRationaleCancelClear: Boolean = false

    private val permissionLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val actionKey = pendingActionKey
        val action = pendingAction ?: actionKey?.let(registeredActions::get)
        pendingAction = null
        pendingActionKey = null
        if (granted && action != null) {
            request(actionKey = actionKey ?: DEFAULT_ACTION_KEY, action = action)
        } else if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permanentlyDenied = !ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.POST_NOTIFICATIONS,
            )
            if (permanentlyDenied) {
                openAppDetailsSettings()
                Toast.makeText(
                    activity,
                    R.string.notification_permission_settings_required,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    init {
        activity.lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_CREATE -> {
                        val restored = activity.savedStateRegistry.consumeRestoredStateForKey(SAVED_STATE_KEY)
                        if (restored != null) {
                            pendingActionKey = restored.getString(KEY_PENDING_ACTION)
                            showingRationale = restored.getBoolean(KEY_SHOWING_RATIONALE, false)
                        }
                        runCatching {
                            activity.savedStateRegistry.registerSavedStateProvider(SAVED_STATE_KEY) {
                                Bundle().apply {
                                    pendingActionKey?.let { putString(KEY_PENDING_ACTION, it) }
                                    putBoolean(KEY_SHOWING_RATIONALE, showingRationale)
                                }
                            }
                        }
                    }

                    Lifecycle.Event.ON_START -> {
                        if (showingRationale && rationaleDialog?.isShowing != true) {
                            showNotificationRationaleDialog()
                        }
                    }

                    Lifecycle.Event.ON_DESTROY -> {
                        rationaleDialog?.let { dialog ->
                            suppressRationaleCancelClear = true
                            runCatching { dialog.dismiss() }
                            suppressRationaleCancelClear = false
                        }
                        rationaleDialog = null
                    }

                    else -> Unit
                }
            },
        )
    }

    fun registerAction(actionKey: String = DEFAULT_ACTION_KEY, action: () -> Unit) {
        registeredActions[actionKey] = action
    }

    fun request(action: () -> Unit) {
        request(actionKey = DEFAULT_ACTION_KEY, action = action)
    }

    fun request(actionKey: String, action: () -> Unit) {
        registeredActions[actionKey] = action
        if (!hasNotificationPermission()) {
            pendingAction = action
            pendingActionKey = actionKey
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ActivityCompat.shouldShowRequestPermissionRationale(
                    activity,
                    Manifest.permission.POST_NOTIFICATIONS,
                )
            ) {
                showNotificationRationaleDialog()
            } else {
                showingRationale = false
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            return
        }

        val alarmManager = activity.getSystemService(AlarmManager::class.java)
        if (alarmManager?.canScheduleExactAlarms() != true) {
            try {
                activity.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = "package:${activity.packageName}".toUri()
                    },
                )
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "无法打开精确闹钟权限设置页", e)
            }
            Toast.makeText(
                activity,
                R.string.exact_alarm_permission_required,
                Toast.LENGTH_LONG,
            ).show()
            return
        }

        if (Build.VERSION.SDK_INT >= 36 &&
            !Build.MANUFACTURER.equals("meizu", ignoreCase = true) &&
            activity.getSystemService(NotificationManager::class.java)
                ?.canPostPromotedNotifications() == false
        ) {
            Toast.makeText(
                activity,
                R.string.live_notification_not_enabled,
                Toast.LENGTH_LONG,
            ).show()
        }

        action()
    }

    private fun showNotificationRationaleDialog() {
        showingRationale = true
        rationaleDialog?.dismiss()
        rationaleDialog = AlertDialog.Builder(activity)
            .setTitle(R.string.notification_permission_rationale_title)
            .setMessage(R.string.notification_permission_rationale_message)
            .setPositiveButton(R.string.action_continue) { _, _ ->
                showingRationale = false
                rationaleDialog = null
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            .setNegativeButton(R.string.action_cancel) { _, _ ->
                showingRationale = false
                rationaleDialog = null
                pendingAction = null
                pendingActionKey = null
            }
            .setOnCancelListener {
                if (!suppressRationaleCancelClear) {
                    showingRationale = false
                    rationaleDialog = null
                    pendingAction = null
                    pendingActionKey = null
                }
            }
            .show()
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = "package:${activity.packageName}".toUri()
        }
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "无法打开应用详情设置页", e)
        }
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                activity,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val ACTION_ENABLE_REMINDER = "enable_reminder"
        const val ACTION_SEND_TEST_NOTIFICATION = "send_test_notification"
        const val ACTION_SCHEDULE_TEST_REMINDER = "schedule_test_reminder"
        private const val DEFAULT_ACTION_KEY = ACTION_ENABLE_REMINDER
        private const val SAVED_STATE_KEY = "com.star.schedule.notification_permission_gate"
        private const val KEY_PENDING_ACTION = "pending_action_key"
        private const val KEY_SHOWING_RATIONALE = "showing_rationale"
        private const val TAG = "NotificationPermission"
    }
}
