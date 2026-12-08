package com.hello.ridemap.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest
import java.security.cert.Certificate

/** 读取当前应用签名证书 SHA1（高德申请 Key 用） */
object SignatureUtils {
    fun getSha1(context: Context): String {
        return try {
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNATURES
                )
            }
            val certificates: Array<Certificate> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.signingInfo?.apkContentsSigners ?: emptyArray()
            } else {
                @Suppress("DEPRECATION")
                packageInfo.signatures ?: emptyArray()
            }
            if (certificates.isEmpty()) return "获取失败"
            val md = MessageDigest.getInstance("SHA1")
            val digest = md.digest(certificates[0].encoded)
            digest.joinToString(":") { "%02X".format(it) }
        } catch (_: Exception) {
            "获取失败"
        }
    }
}
