package com.hello.ridemap.util

import android.content.Context
import android.content.SharedPreferences
import com.amap.api.location.AMapLocationClient
import com.amap.api.maps.MapsInitializer
import com.amap.api.services.core.ServiceSettings

/** 高德 Key 本地存储与运行时应用（Key 不再编进 APK） */
object AmapKeyStore {
    private const val PREF_NAME = "ridemap_settings"
    private const val KEY_AMAP = "amap_key"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun get(context: Context): String = prefs(context).getString(KEY_AMAP, "").orEmpty()

    fun save(context: Context, key: String) {
        prefs(context).edit().putString(KEY_AMAP, key.trim()).apply()
    }

    fun hasKey(context: Context): Boolean = get(context).isNotBlank()

    /**
     * 把已保存的 Key 应用到三个 SDK。必须在任何 MapView / LocationClient / 搜索对象创建前调用。
     */
    fun apply(context: Context) {
        val key = get(context)
        if (key.isBlank()) return
        try {
            MapsInitializer.setApiKey(key)
            AMapLocationClient.setApiKey(key)
            ServiceSettings.getInstance().setApiKey(key)
        } catch (_: Exception) {
        }
    }
}
