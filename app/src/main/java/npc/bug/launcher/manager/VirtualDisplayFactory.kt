package npc.bug.launcher.manager

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Build
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.Keep

/**
 * VirtualDisplay 创建工具，三条通道共用：
 *  - [ShizukuVDService]（shell uid 下的 Shizuku UserService，trusted display）
 *  - [ShellVDHelper]（ADB app_process，需先拿 system Context）
 *  - EmbeddedAppManager 本进程直建（无 CREATE_VIRTUAL_DISPLAY 权限，只能 untrusted）
 *
 * 关键：PICO OS 6（基于 Android 16）重排了 VirtualDisplay flag 位，与旧 SDK 完全不同。
 * 设备 framework（android.hardware.display.DisplayManager）实测：
 *  - VIRTUAL_DISPLAY_FLAG_PUBLIC                     = 0x1
 *  - VIRTUAL_DISPLAY_FLAG_PRESENTATION               = 0x2
 *  - VIRTUAL_DISPLAY_FLAG_SECURE                     = 0x4
 *  - VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY           = 0x8
 *  - VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR                = 0x10
 *  - VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH             = 0x40
 *  - VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL = 0x100
 *  - VIRTUAL_DISPLAY_FLAG_TRUSTED                    = 0x400
 *  - VIRTUAL_DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED    = 0x2000
 *  - VIRTUAL_DISPLAY_FLAG_OWN_FOCUS                  = 0x4000
 *
 * 绝不能引用 SDK 的 DisplayManager.VIRTUAL_DISPLAY_FLAG_* 常量：它们是
 * static final int，会按 compileSdk 的旧编号（0x20/0x10/0x40）在编译期内联进
 * dex，运行时含义全错（旧 0x10 在新机上恰好是 AUTO_MIRROR，旧 0x40 变成
 * SUPPORTS_TOUCH）——这正是此前虚拟屏全黑的根因：建成了"镜像内建屏"的非
 * trusted 屏，而 PICO 空间合成器接管的内建屏无可镜像内容。
 *
 * DisplayManagerService 侧规则（services.jar 实测）：
 *  - PUBLIC(0x1) 且无 OWN_CONTENT(0x8) → 自动补 AUTO_MIRROR(0x10)（镜像屏）
 *  - OWN_CONTENT(0x8) 与 AUTO_MIRROR(0x10) 同时存在 → 剥离 AUTO_MIRROR
 *  - TRUSTED(0x400) 需要 ADD_TRUSTED_DISPLAY 权限，shell uid 2000 已授予
 */
@Keep
object VirtualDisplayFactory {

    private const val TAG = "VirtualDisplayFactory"

    // PICO OS 6 / Android 16 新位值（见类注释），禁止替换成 SDK 常量
    private const val FLAG_PUBLIC = 0x1
    private const val FLAG_PRESENTATION = 0x2
    private const val FLAG_OWN_CONTENT_ONLY = 0x8
    private const val FLAG_SUPPORTS_TOUCH = 0x40
    private const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 0x100
    private const val FLAG_TRUSTED = 0x400
    private const val FLAG_OWN_DISPLAY_GROUP = 0x800
    private const val FLAG_TOUCH_FEEDBACK_DISABLED = 0x2000
    private const val FLAG_OWN_FOCUS = 0x4000

    /**
     * 创建 VirtualDisplay。
     * @param context 普通 App Context 或 app_process 里的 system Context 均可
     * @param surface 初始 Surface，可为 null（随后 VirtualDisplay.setSurface 绑定）
     * @param trusted 是否请求 trusted display（第三方 Activity 可启动）；
     *                仅 shell/root 特权进程可传 true，普通进程会被权限校验拒绝
     */
    fun create(
        context: Context,
        name: String,
        width: Int,
        height: Int,
        density: Int,
        surface: Surface?,
        trusted: Boolean
    ): VirtualDisplay? {
        // trusted 组合（PICO 实测迭代）：PRIVATE 屏（无 PUBLIC/PRESENTATION）。
        //
        // 为何不能用 PUBLIC：PICO 的 com.pico.xr.openxr_runtime（空间合成器，
        // uid 1000）会向每个 PUBLIC 虚拟屏添加一个全屏"场景渲染窗口"
        // （ty=PRESENTATION、铺满整屏，dumpsys window 里表现为该屏的
        // mCurrentFocus/mObscuringWindow），窗口内容是整个空间场景的实时
        // 镜像 —— 它盖在应用窗口之上，嵌入窗口因此只能看到"整个系统的画面"
        // （还与自身形成无限递归）。对照：PICO 自家 com.pxr.scenarioprovider
        // 的虚拟屏是 PRIVATE（OWN_CONTENT_ONLY+TRUSTED+OWN_FOCUS，无
        // PUBLIC/PRESENTATION），其上没有 runtime 场景窗口，应用窗口可正常
        // 成为该屏内容。
        //
        // PRIVATE 屏上启动应用：shell(uid 2000) 是屏 owner，ATMS 对私有屏的
        // "仅 owner/特权者可启动"校验以 ownerUid 放行（am start --display 以
        // shell 身份执行）；TRUSTED 保留用于第三方 Activity 权限，
        // OWN_FOCUS 仍是持续渲染的关键，SUPPORTS_TOUCH 保留触摸注入能力。
        val flags = if (trusted) {
            FLAG_OWN_CONTENT_ONLY or
                FLAG_SUPPORTS_TOUCH or
                FLAG_DESTROY_CONTENT_ON_REMOVAL or FLAG_TRUSTED or
                FLAG_OWN_FOCUS
        } else {
            FLAG_OWN_CONTENT_ONLY
        }
        Log.i(TAG, "createVirtualDisplay name=$name ${width}x$height dpi=$density trusted=$trusted flags=0x${flags.toString(16)}")
        return try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

            val vd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // API 34+：公开 Builder，flags 确定生效。
                // 关键时序：与 VoyageOS 一致，建屏 config 不带 surface，拿到
                // VirtualDisplay 后再 setSurface。PICO 空间合成器会对"建屏时带
                // surface"的屏注册场景输出（整空间场景镜像进 surface），事后
                // setSurface 拿到的才是该屏 layerStack 的真实内容。
                val config = VirtualDisplayConfig.Builder(name, width, height, density)
                    .setFlags(flags)
                    .build()
                dm.createVirtualDisplay(config, null, null)
            } else {
                @Suppress("DEPRECATION")
                dm.createVirtualDisplay(name, width, height, density, null, flags)
            }
            if (vd != null && surface != null) vd.setSurface(surface)
            vd
        } catch (e: SecurityException) {
            Log.e(TAG, "createVirtualDisplay permission denied (trusted=$trusted)", e)
            null
        } catch (e: Throwable) {
            Log.e(TAG, "createVirtualDisplay failed (name=$name, trusted=$trusted)", e)
            null
        }
    }

    /**
     * app_process 启动的独立进程（[ShellVDHelper]）没有 Application Context，
     * 通过 ActivityThread.systemMain() 拿 system Context。
     * 注意：systemMain 内部会 new Handler，要求当前线程已有 Looper——
     * binder 线程 / app_process 主线程默认没有，这里自行 prepare。
     */
    fun systemContext(): Context? = try {
        if (Looper.myLooper() == null) Looper.prepare()
        val at = Class.forName("android.app.ActivityThread")
            .getMethod("systemMain").invoke(null)
        Class.forName("android.app.ActivityThread")
            .getMethod("getSystemContext").invoke(at) as? Context
    } catch (e: Throwable) {
        Log.e(TAG, "systemContext failed", e)
        null
    }

    /** uid 2000(shell) 对应的包名；DMS/AMS 都强制 packageName 必须与 calling uid 一致 */
    private const val SHELL_PACKAGE = "com.android.shell"

    /**
     * shell(uid 2000) 进程可用的 Context：从任意已有 Context 派生 com.android.shell
     * 包上下文（不加载其代码）。DisplayManagerService 强制
     * "packageName must match the calling uid"，只有该包与 uid 2000 匹配。
     * 不依赖 ActivityThread/systemMain，可直接在 binder 线程调用。
     */
    fun shellContext(base: Context): Context? = try {
        base.createPackageContext(SHELL_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
    } catch (e: Throwable) {
        Log.e(TAG, "createPackageContext($SHELL_PACKAGE) failed", e)
        null
    }
}
