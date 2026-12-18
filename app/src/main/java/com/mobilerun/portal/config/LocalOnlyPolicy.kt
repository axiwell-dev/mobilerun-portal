package com.mobilerun.portal.config

import com.mobilerun.portal.BuildConfig
import com.mobilerun.portal.api.ApiResponse

/**
 * Fiona local-only build policy.
 *
 * The flags come from BuildConfig (app/build.gradle.kts), so no UI toggle,
 * ContentProvider write, or stored preference can re-enable a disabled
 * surface at runtime. Portal is only the local hands/eyes: HTTP/WebSocket
 * on loopback (reachable from a computer via `adb forward`), accessibility
 * tree, gestures, keyboard, screenshots and overlay.
 */
object LocalOnlyPolicy {
    val localOnly: Boolean = BuildConfig.FIONA_LOCAL_ONLY
    val cloudReverseEnabled: Boolean = BuildConfig.ENABLE_CLOUD_REVERSE
    val webRtcEnabled: Boolean = BuildConfig.ENABLE_WEBRTC
    val smsGatewayEnabled: Boolean = BuildConfig.ENABLE_SMS_GATEWAY
    val fileEndpointsEnabled: Boolean = BuildConfig.ENABLE_FILE_ENDPOINTS
    val apkInstallFromUrlEnabled: Boolean = BuildConfig.ENABLE_APK_INSTALL_FROM_URL

    const val LOOPBACK_HOST = "127.0.0.1"

    fun disabled(surface: String): ApiResponse.Error =
        ApiResponse.Error("disabled_in_fiona_local_build: $surface")

    /** True when [method] (already normalized) belongs to a disabled surface. */
    fun isDisabledMethod(method: String): String? = when {
        !cloudReverseEnabled && method.startsWith("cloud/") -> "cloud"
        !webRtcEnabled && (method.startsWith("webrtc/") || method.startsWith("stream/")) -> "webrtc"
        !smsGatewayEnabled && method.startsWith("sms/") -> "sms"
        !fileEndpointsEnabled && method.startsWith("files/") -> "files"
        !apkInstallFromUrlEnabled && method == "install" -> "install"
        else -> null
    }
}
