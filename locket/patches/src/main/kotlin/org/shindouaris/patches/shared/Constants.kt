package org.shindouaris.patches.shared

import app.morphe.patcher.patch.*

internal object Constants {
    const val LOCKET_PACKAGE_NAME = "com.locket.Locket"
    val LOCKET_COMPATIBILITY = Compatibility(
        name = "Locket Widget",
        packageName = LOCKET_PACKAGE_NAME,
        apkFileType = ApkFileType.APKM,
        appIconColor = 0xFFB000,
        signatures = setOf(
            "f7dd2c755cbbdf342b216c453e76e2ffcb34d688e5f91499bec0341648cbcb16",
        ),
        targets = listOf(
            AppTarget(
                version = "2.6.2",
                versionCode = 688,
                minSdk = 29,
                description = "Stable 688, Android 10+.",
            ),
        ),
    )
}
