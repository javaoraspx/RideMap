package com.hello.ridemap.location

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import com.amap.api.location.AMapLocationListener
import com.hello.ridemap.MainActivity
import com.hello.ridemap.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow

/** 定位事件总线：服务把定位点发给 ViewModel */
object RideLocationBus {
    private val _locations = MutableSharedFlow<LocationSample>(extraBufferCapacity = 128)
    val locations: SharedFlow<LocationSample> = _locations
    val serviceRunning = MutableStateFlow(false)

    fun emit(sample: LocationSample) {
        _locations.tryEmit(sample)
    }
}

data class LocationSample(
    val lat: Double,
    val lng: Double,
    val speed: Float,
    val accuracy: Float,
    val altitude: Double,
    val time: Long,
    val errorCode: Int,
    val errorInfo: String,
    val city: String = "",
    val bearing: Float = 0f
)

/** 前台定位服务：保证骑行过程中持续采集定位点 */
class RideLocationService : Service() {

    private var locationClient: AMapLocationClient? = null
    private val listener = AMapLocationListener { loc ->
        if (loc == null) return@AMapLocationListener
        RideLocationBus.emit(
            LocationSample(
                lat = loc.latitude,
                lng = loc.longitude,
                speed = loc.speed,
                accuracy = loc.accuracy,
                altitude = loc.altitude,
                time = loc.time,
                errorCode = loc.errorCode,
                errorInfo = loc.errorInfo ?: "",
                city = loc.city ?: "",
                bearing = loc.bearing
            )
        )
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        try {
            locationClient = AMapLocationClient(applicationContext).apply {
                setLocationListener(listener)
                setLocationOption(AMapLocationClientOption().apply {
                    locationMode = AMapLocationClientOption.AMapLocationMode.Hight_Accuracy
                    interval = 1500L
                    isOnceLocation = false
                    isNeedAddress = true
                    isSensorEnable = true
                    isMockEnable = false
                    httpTimeOut = 20000L
                })
                startLocation()
            }
        } catch (e: Exception) {
            // 定位 SDK 初始化失败不应导致服务崩溃；错误会通过定位回调体现
        }
        RideLocationBus.serviceRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            locationClient?.stopLocation()
            locationClient?.onDestroy()
        } catch (_: Exception) {
        }
        locationClient = null
        RideLocationBus.serviceRunning.value = false
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "骑行定位",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "正在后台记录骑行轨迹" }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val pendingIntent = android.app.PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) android.app.PendingIntent.FLAG_IMMUTABLE else 0
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("骑行记录中")
            .setContentText("正在记录速度、里程与轨迹")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "ridemap_location"
        private const val NOTIFICATION_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, RideLocationService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RideLocationService::class.java))
        }
    }
}
