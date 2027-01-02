package org.melodee.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Runtime permission introduced in Android 17 (API 37) for local/LAN traffic.
 *
 * Self-hosted Melodee servers are frequently reached on private RFC1918 addresses
 * (directly or through split-horizon DNS on Wi-Fi).
 */
@SuppressLint("InlinedApi")
internal const val LOCAL_NETWORK_PERMISSION: String = Manifest.permission.ACCESS_LOCAL_NETWORK

/** Android 17 (API 37) enforces Local Network Protection for apps targeting API 37+. */
internal fun requiresLocalNetworkPermission(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
    sdkInt >= Build.VERSION_CODES.CINNAMON_BUN

/** True below API 37, or when `ACCESS_LOCAL_NETWORK` has been granted. */
internal fun hasLocalNetworkAccess(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean {
    if (!requiresLocalNetworkPermission(sdkInt)) return true
    return ContextCompat.checkSelfPermission(context, LOCAL_NETWORK_PERMISSION) ==
        PackageManager.PERMISSION_GRANTED
}

/**
 * Decide whether a manual tap to enable a permission should open Android App Settings
 * instead of re-launching the runtime prompt (which the OS suppresses after permanent denial).
 */
internal fun shouldOpenSystemSettingsForPermission(
    wasDeniedBefore: Boolean,
    shouldShowRationale: Boolean,
): Boolean = wasDeniedBefore && !shouldShowRationale

/** Opens this app's Android system details screen so the user can change permissions. */
internal fun openAppPermissionSettings(context: Context) {
    ignoreFailure {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** Unwraps [ContextWrapper] layers to locate the hosting [Activity], if any. */
internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
