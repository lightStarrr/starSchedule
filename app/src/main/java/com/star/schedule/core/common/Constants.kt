package com.star.schedule.core.common

object Constants {
    const val PREF_CURRENT_TIMETABLE = "current_timetable"
    const val PREF_REMINDER_ENABLED_TIMETABLE = "reminder_enabled_timetable"
    const val PREF_WAKEUP_SIMULATION_ENABLED = "wakeup_simulation_enabled"
    const val PREF_TIMETABLE_SIMULATION_ENABLED = "timetable_simulation_enabled"
    const val PREF_WAKEUP_SIMULATION_ITEM_ENABLED = "wakeup_simulation_item_enabled"
    const val PREF_WAKEUP_STARTUP_HINT_DISMISSED = "wakeup_startup_hint_dismissed"
    const val PREF_NOTIFY_ONLY_FOR_FIRST_CONTINUOUS_CLASS = "notify_only_for_first_continuous_class"
    const val PREF_LIVE_CAPSULE_BG_COLOR = "live_capsule_bg_color"
    const val PREF_LIVE_CAPSULE_ICON_PATH = "live_capsule_icon_path"
    const val PREF_FLYME_LIVE_TEMPLATE = "flyme_live_template"
    const val PREF_HIDE_FROM_RECENTS = "hide_from_recents"
    const val PREF_STARTUP_HINT_CLOSED = "startup_hint_closed"
    const val PREF_UPDATE_INCLUDE_SNAPSHOTS = "update_include_snapshots"

    /**
     * 是否允许上传匿名使用统计。
     *
     * 也是云端 AI 的开关：AI 请求必须带设备令牌，没有注册就拿不到令牌，
     * 所以两者共用同一个偏好，避免出现「关掉统计但还在用云端 AI」的矛盾状态。
     */
    const val PREF_PRIVACY_DATA_ENABLED = "privacy_data_enabled"

    /** 当前选中的 AI 服务商 id；`cloud` 是内置云端服务，其余为自建服务商。 */
    const val PREF_AI_PROVIDER_ID = "ai_provider_id"

    /** 内置云端服务商的固定 id。 */
    const val AI_PROVIDER_CLOUD = "cloud"

    /** 没有选中任何服务商（菜单里的「无」），AI 功能视为关闭。 */
    const val AI_PROVIDER_NONE = ""

    /**
     * 选中的云端模型 alias。
     *
     * 存 alias 而不是模型 UUID：后台约定 alias 全局唯一，而 UUID 是模型行主键，
     * 模型删掉重加会变、alias 不变；请求时服务端也能按 alias 解析。
     * 空串表示「跟随服务端默认」，即请求里不带 model。
     */
    const val PREF_AI_MODEL_ALIAS = "ai_model_alias"

    /**
     * 选中的思考强度（minimal / low / medium / high）。
     *
     * 空串表示「跟随模型默认」，即请求里不带 `reasoning_effort`。
     * 服务端只对 `reasoning.mode = effort` 的模型接受这个字段，别的一律 400。
     */
    const val PREF_AI_REASONING_EFFORT = "ai_reasoning_effort"

    /** AI 模型请求失败后的最大自动重试次数（0–10，缺省为 5）。 */
    const val PREF_AI_MAX_RETRIES = "ai_max_retries"
    const val PREF_TIMETABLE_WALLPAPER_PREFIX = "timetable_wallpaper_"

    /** 最近用过的壁纸列表（跨课表共享，最新在前），值是 JSON 数组。 */
    const val PREF_WALLPAPER_RECENTS = "wallpaper_recents"

    /** 数据源自动刷新间隔天数；0 表示关闭自动刷新。 */
    const val PREF_DATASOURCE_REFRESH_INTERVAL_DAYS = "datasource_refresh_interval_days"

    /** 数据源刷新状态键前缀，按源 id 各存一份。 */
    const val PREF_DATASOURCE_STATE_PREFIX = "datasource_state_"

    /** 表情选择器的「最近使用」：JSON 字符串数组，最新在前。 */
    const val PREF_EMOJI_PICKER_RECENTS = "emoji_picker_recents"

    /** 缺省视为开启：老用户升级后继续上报，只有明确关掉才停。 */
    fun isDataCollectionEnabled(value: String?): Boolean = value != "false"

    fun timetableWallpaperPreference(timetableId: Long): String =
        "$PREF_TIMETABLE_WALLPAPER_PREFIX$timetableId"

    fun datasourceLastSuccessKey(sourceId: String): String =
        "${PREF_DATASOURCE_STATE_PREFIX}${sourceId}_last_success"

    fun datasourceLastErrorKey(sourceId: String): String =
        "${PREF_DATASOURCE_STATE_PREFIX}${sourceId}_last_error"
}
