package com.example.myapplication.platform

import android.os.Build

object PlatformInfo {
    fun getPlatformInfo(): Map<String, Any?> {
        return mapOf(
            "os" to "Android",
            "version" to Build.VERSION.RELEASE,
            "sdkInt" to Build.VERSION.SDK_INT,
            "model" to Build.MODEL,
            "manufacturer" to Build.MANUFACTURER,
            "brand" to Build.BRAND,
            "device" to Build.DEVICE,
            "hardware" to Build.HARDWARE
        )
    }
}
