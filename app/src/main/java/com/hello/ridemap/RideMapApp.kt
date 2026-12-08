package com.hello.ridemap

import android.app.Application
import com.amap.api.location.AMapLocationClient
import com.amap.api.maps.MapsInitializer
import com.amap.api.services.core.ServiceSettings
import com.hello.ridemap.util.AmapKeyStore

class RideMapApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 高德 SDK 合规要求：初始化前设置隐私声明与同意状态
        MapsInitializer.updatePrivacyShow(this, true, true)
        MapsInitializer.updatePrivacyAgree(this, true)
        AMapLocationClient.updatePrivacyShow(this, true, true)
        AMapLocationClient.updatePrivacyAgree(this, true)
        ServiceSettings.updatePrivacyShow(this, true, true)
        ServiceSettings.updatePrivacyAgree(this, true)

        // 应用用户在设置页保存的高德 Key（须在任何地图/定位/搜索组件创建前）
        AmapKeyStore.apply(this)
    }
}
