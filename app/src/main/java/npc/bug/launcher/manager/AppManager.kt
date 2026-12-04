package npc.bug.launcher.manager

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Rect
import android.graphics.drawable.Drawable
import npc.bug.launcher.data.AppEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class AppInfo(
    val packageName: String,
    val appName: String,
    val icon: Drawable?,
    val versionName: String,
    val versionCode: Long
)

@Singleton
class AppManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val packageManager: PackageManager
) {
    private val _installedApps = MutableStateFlow<List<AppInfo>>(emptyList())
    val installedApps: StateFlow<List<AppInfo>> = _installedApps

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    @Suppress("DEPRECATION")
    suspend fun scanInstalledApps(): List<AppInfo> {
        _isLoading.value = true
        return withContext(Dispatchers.IO) {
            val launchIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolveInfos: List<ResolveInfo> =
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    packageManager.queryIntentActivities(
                        launchIntent,
                        PackageManager.ResolveInfoFlags.of(0L)
                    )
                } else {
                    packageManager.queryIntentActivities(launchIntent, 0)
                }

            val apps = resolveInfos.map { resolveInfo ->
                val packageName = resolveInfo.activityInfo.packageName
                val appInfo = try {
                    packageManager.getApplicationInfo(packageName, 0)
                } catch (e: PackageManager.NameNotFoundException) {
                    null
                }

                AppInfo(
                    packageName = packageName,
                    appName = resolveInfo.loadLabel(packageManager).toString(),
                    icon = try {
                        resolveInfo.loadIcon(packageManager)
                    } catch (e: Exception) {
                        packageManager.defaultActivityIcon
                    },
                    versionName = try {
                        safeGetPackageInfo(packageName)?.versionName ?: ""
                    } catch (e: Exception) { "" },
                    versionCode = try {
                        safeGetLongVersionCode(packageName)
                    } catch (e: Exception) { 0L }
                )
            }.sortedBy { it.appName }

            _installedApps.value = apps
            _isLoading.value = false
            apps
        }
    }

    @Suppress("DEPRECATION")
    private fun safeGetPackageInfo(packageName: String): android.content.pm.PackageInfo? {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(0L)
            )
        } else {
            packageManager.getPackageInfo(packageName, 0)
        }
    }

    @Suppress("DEPRECATION")
    private fun safeGetLongVersionCode(packageName: String): Long {
        val pi = safeGetPackageInfo(packageName) ?: return 0L
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            pi.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
    }

    fun launchApp(packageName: String): Boolean {
        return try {
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                launchIntent.putExtra("pico.vr.position", "near")
                context.startActivity(launchIntent)
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 以悬浮窗（Freeform 模式）启动应用。
     * 使用 ActivityOptions.setLaunchBounds 在屏幕中央以小窗口形式打开。
     */
    fun launchInFloatingWindow(packageName: String): Boolean {
        return try {
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent == null) return false
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // Freeform 模式：0x00002000 在 API 24+ 可用
            launchIntent.addFlags(0x00002000)
            launchIntent.putExtra("pico.vr.position", "near")

            val options = ActivityOptions.makeBasic()
            // 设置初始窗口位置和大小（屏幕中央偏上）
            val bounds = Rect(160, 100, 880, 640)
            options.setLaunchBounds(bounds)

            context.startActivity(launchIntent, options.toBundle())
            true
        } catch (e: Exception) {
            // 某些设备不支持 freeform，降级为普通启动
            launchApp(packageName)
        }
    }

    fun getAppInfo(packageName: String): AppInfo? {
        return try {
            val appInfo = packageManager.getApplicationInfo(packageName, 0)
            val packageInfo = safeGetPackageInfo(packageName)
            AppInfo(
                packageName = packageName,
                appName = packageManager.getApplicationLabel(appInfo).toString(),
                icon = packageManager.getApplicationIcon(packageName),
                versionName = packageInfo?.versionName ?: "",
                versionCode = packageInfo?.let { safeGetLongVersionCode(packageName) } ?: 0L
            )
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    fun getAppIcon(packageName: String): Drawable? {
        return try {
            packageManager.getApplicationIcon(packageName)
        } catch (e: Exception) {
            null
        }
    }

    fun uninstallApp(packageName: String) {
        val intent = Intent(Intent.ACTION_DELETE, android.net.Uri.fromParts("package", packageName, null))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.putExtra("pico.vr.position", "near")
        context.startActivity(intent)
    }

    fun openAppSettings(packageName: String) {
        val intent = Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", packageName, null)
        )
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.putExtra("pico.vr.position", "near")
        context.startActivity(intent)
    }

    fun openPermissionSettings(packageName: String) {
        val intent = Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", packageName, null)
        )
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.putExtra("pico.vr.position", "near")
        context.startActivity(intent)
    }

    /**
     * 打开应用商店详情。
     *
     * PICO 商店内部路由（从商店 APK 中提取）为：
     * picostore://detail/app/{trackId}?id={appId}&pkg={包名}
     * 这里只有包名，trackId 用 0 占位、id 留空，由商店按 pkg 定位到应用详情页。
     */
    fun openStorePage(packageName: String) {
        val detailUri = android.net.Uri.parse(
            "picostore://detail/app/0?id=&pkg=${android.net.Uri.encode(packageName)}"
        )
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, detailUri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        } catch (_: Exception) {
        }
    }

    fun getInstalledAppsList(): List<AppInfo> {
        return _installedApps.value
    }

    fun getAppIconByteArray(packageName: String): ByteArray {
        return try {
            val drawable = getAppIcon(packageName)
            if (drawable != null) {
                val bitmap = android.graphics.Bitmap.createBitmap(
                    drawable.intrinsicWidth.coerceAtLeast(48),
                    drawable.intrinsicHeight.coerceAtLeast(48),
                    android.graphics.Bitmap.Config.ARGB_8888
                )
                val canvas = android.graphics.Canvas(bitmap)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                val outputStream = java.io.ByteArrayOutputStream()
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, outputStream)
                outputStream.toByteArray()
            } else {
                byteArrayOf()
            }
        } catch (e: Exception) {
            byteArrayOf()
        }
    }
}