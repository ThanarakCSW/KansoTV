package com.kanso.tv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Resolves and caches direct launch Intents for core TV actions to avoid repeated
 * PackageManager queries during normal launcher usage.
 */
class AppLauncher(private val context: Context) {

    private val pm: PackageManager = context.packageManager
    private val intentCache = HashMap<String, Intent>(8)

    fun launchTv(): Boolean = launchCached("core:tv") { resolveTvIntent() }

    fun launchYouTube(): Boolean = launchCached("core:youtube") { resolveYouTubeIntent() }

    fun launchSettings(): Boolean = launchCached("core:settings") { resolveSettingsIntent() }

    fun launchBrowser(): Boolean = launchCached("core:browser") { resolveBrowserIntent() }

    fun launchPackage(packageName: String): Boolean =
        launchCached("pkg:$packageName") { resolvePackageIntent(packageName) }

    fun launchComponent(packageName: String, className: String): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(packageName, className)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        return startSafely(intent)
    }

    fun clearCache() {
        intentCache.clear()
    }

    private inline fun launchCached(key: String, resolver: () -> Intent?): Boolean {
        val cached = intentCache[key]
        if (cached != null && startSafely(cached)) {
            return true
        }
        val resolved = resolver() ?: return false
        resolved.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (startSafely(resolved)) {
            intentCache[key] = resolved
            return true
        }
        return false
    }

    private fun startSafely(intent: Intent): Boolean {
        return try {
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolveTvIntent(): Intent? {
        val candidates = listOf(
            ComponentName("com.android.tv", "com.android.tv.TvActivity"),
            ComponentName("com.android.tv", "com.android.tv.MainActivity"),
            ComponentName("com.google.android.tv", "com.android.tv.TvActivity")
        )
        for (component in candidates) {
            componentIntentIfLaunchable(component)?.let { return it }
        }
        resolvePackageIntent("com.android.tv")?.let { return it }
        resolvePackageIntent("com.google.android.tv")?.let { return it }

        val tvUriIntent = Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI)
        if (pm.resolveActivity(tvUriIntent, PackageManager.MATCH_DEFAULT_ONLY) != null) {
            return tvUriIntent
        }
        return null
    }

    private fun resolveYouTubeIntent(): Intent? {
        val candidates = listOf(
            ComponentName(
                "com.google.android.youtube.tv",
                "com.google.android.apps.youtube.tv.cobalt.activity.ShellActivity"
            )
        )
        for (component in candidates) {
            componentIntentIfLaunchable(component)?.let { return it }
        }
        return resolvePackageIntent("com.google.android.youtube.tv")
            ?: resolvePackageIntent("com.google.android.youtube")
            ?: resolvePackageIntent("com.teamsmart.videomanager.tv")
    }

    private fun resolveSettingsIntent(): Intent? {
        val systemSettings = Intent(Settings.ACTION_SETTINGS)
        if (pm.resolveActivity(systemSettings, PackageManager.MATCH_DEFAULT_ONLY) != null) {
            return systemSettings
        }
        val candidates = listOf(
            ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings"),
            ComponentName("com.hikeen.settings", "com.hikeen.settings.SettingsActivity"),
            ComponentName("com.realtek.tv.settings", "com.realtek.tv.settings.MainSettings")
        )
        for (component in candidates) {
            componentIntentIfLaunchable(component)?.let { return it }
        }
        return resolvePackageIntent("com.android.tv.settings")
            ?: resolvePackageIntent("com.android.settings")
    }

    private fun resolveBrowserIntent(): Intent? {
        val candidates = listOf(
            ComponentName("com.android.chrome", "com.google.android.apps.chrome.Main")
        )
        for (component in candidates) {
            componentIntentIfLaunchable(component)?.let { return it }
        }
        resolvePackageIntent("com.android.chrome")?.let { return it }

        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        if (pm.resolveActivity(webIntent, PackageManager.MATCH_DEFAULT_ONLY) != null) {
            return webIntent
        }
        return null
    }

    private fun componentIntentIfLaunchable(componentName: ComponentName): Intent? {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            component = componentName
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        val info = pm.resolveActivity(intent, 0) ?: return null
        return if (info.activityInfo?.exported == true) intent else null
    }

    private fun resolvePackageIntent(packageName: String): Intent? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            pm.getLeanbackLaunchIntentForPackage(packageName)?.let { return it }
        }
        return pm.getLaunchIntentForPackage(packageName)
    }

    companion object {
        /**
         * Loads an application's icon scaled down to [maxSizePx] to minimize heap usage on low-RAM TVs.
         */
        fun loadSmallAppIcon(pm: PackageManager, packageName: String, maxSizePx: Int): Drawable? {
            return try {
                val raw = pm.getApplicationIcon(packageName)
                downscaleDrawableIfLarge(raw, maxSizePx)
            } catch (_: Throwable) {
                null
            }
        }

        fun downscaleDrawableIfLarge(drawable: Drawable, maxSizePx: Int): Drawable {
            if (drawable is BitmapDrawable && drawable.bitmap != null) {
                val bmp = drawable.bitmap
                if (bmp.width <= maxSizePx && bmp.height <= maxSizePx) {
                    return drawable
                }
                val scaled = Bitmap.createScaledBitmap(bmp, maxSizePx, maxSizePx, true)
                return BitmapDrawable(null, scaled)
            }
            val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: maxSizePx
            val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: maxSizePx
            if (w <= maxSizePx && h <= maxSizePx) {
                return drawable
            }
            val bitmap = Bitmap.createBitmap(maxSizePx, maxSizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, maxSizePx, maxSizePx)
            drawable.draw(canvas)
            return BitmapDrawable(null, bitmap)
        }
    }
}
