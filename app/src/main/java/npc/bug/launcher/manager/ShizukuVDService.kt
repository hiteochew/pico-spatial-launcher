package npc.bug.launcher.manager

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Log
import android.view.Surface
import androidx.annotation.Keep
import java.util.concurrent.ConcurrentHashMap

/**
 * Shizuku UserService：由 Shizuku server 在独立进程内以 shell(2000)/root(0) uid
 * 实例化本类，启动台通过 binder(AIDL) 调用其方法，完全绕开 SELinux 对
 * untrusted_app -> shell unix socket 的 connectto 拦截。
 *
 * Shizuku 约定（参见 RikkaApps/Shizuku-API demo）：
 *  - 类必须有单个 [Context] 参数的构造器，Shizuku bootstrap 反射实例化；
 *  - 实例本身就是 AIDL Stub，ServiceConnection.onServiceConnected 收到的
 *    IBinder 即本对象；
 *  - 类名通过 ComponentName 指定，@Keep 防止收缩/混淆（debug 虽未开混淆也加上保险）。
 */
@Keep
class ShizukuVDService @Keep constructor(
    private val context: Context
) : IVirtualDisplayService.Stub() {

    companion object {
        private const val TAG = "ShizukuVDService"
    }

    private val displays = ConcurrentHashMap<String, android.hardware.display.VirtualDisplay>()

    /** 当前活跃的捕获容器（桥回调为单例，同时只支持一路捕获） */
    @Volatile
    private var activeCaptureContainer: Int = -1

    /** 启动台注册的捕获事件回调 */
    @Volatile
    private var captureListener: ISpatialCaptureListener? = null

    /**
     * 特权进程可用的 Context（按优先级）：
     *  - shellCtx：com.android.shell 包上下文，与 uid 2000 匹配——DMS 强制
     *    "packageName must match the calling uid"，这是唯一能过校验的选择；
     *  - sysCtx：system 上下文（package=android，uid 1000），兜底。
     */
    private val shellCtx: Context? by lazy {
        // 直接从 Shizuku 注入的 app context 派生 com.android.shell 包上下文，
        // 不依赖 ActivityThread（systemMain 在无 Looper 的 binder 线程会崩）
        runCatching { VirtualDisplayFactory.shellContext(context) }.getOrNull()
    }
    private val sysCtx: Context? by lazy {
        runCatching { VirtualDisplayFactory.systemContext() }.getOrNull()
    }

    init {
        Log.i(TAG, "ShizukuVDService instantiated, uid=${Process.myUid()} pid=${Process.myPid()}")
    }

    override fun ping(): Boolean = true

    override fun getUid(): Int = Process.myUid()

    override fun createVirtualDisplay(
        id: String?,
        surface: Surface?,
        width: Int,
        height: Int,
        density: Int
    ): Int {
        if (id == null) return -1
        // 重复创建（重试/重新绑定）时先释放旧的
        displays.remove(id)?.let { old ->
            runCatching { old.release() }
        }

        // 依次尝试（每次失败的具体异常由 VirtualDisplayFactory 打出）：
        //  1. shellCtx + TRUSTED —— 包名 com.android.shell 与 uid 2000 匹配（正解）；
        //  2. sysCtx   + TRUSTED —— package=android/uid 1000 兜底；
        //  3. shellCtx 无 TRUSTED —— 最后尝试。
        var vd: android.hardware.display.VirtualDisplay? = null
        var via = "?"
        for (attempt in 0..2) {
            val ctx = if (attempt == 1) sysCtx else shellCtx
            if (ctx == null) continue
            val trusted = attempt != 2
            vd = VirtualDisplayFactory.create(
                ctx, "LauncherVD_$id", width, height, density, surface, trusted
            )
            if (vd != null) {
                via = "${ctx.packageName}(trusted=$trusted)"
                break
            }
        }
        if (vd == null) {
            Log.e(TAG, "createVirtualDisplay: all attempts failed for $id")
            return -1
        }

        val displayId = vd.display?.displayId ?: -1
        if (displayId < 0) {
            runCatching { vd.release() }
            return -1
        }

        displays[id] = vd
        Log.i(TAG, "VD created for $id, displayId=$displayId via $via")
        return displayId
    }

    override fun setSurface(id: String?, surface: Surface?) {
        if (id == null) return
        val vd = displays[id] ?: run {
            Log.w(TAG, "setSurface: no display for $id")
            return
        }
        try {
            vd.surface = surface
            Log.i(TAG, "surface updated for $id")
        } catch (e: Exception) {
            Log.e(TAG, "setSurface failed for $id", e)
        }
    }

    override fun releaseVirtualDisplay(id: String?) {
        if (id == null) return
        displays.remove(id)?.let { vd ->
            runCatching { vd.release() }
            Log.i(TAG, "VD released for $id")
        }
    }

    /** 合法包名校验：只允许包名字符，杜绝命令注入（exec 为数组形式本身也不经 shell） */
    private fun isValidPackageName(name: String?): Boolean =
        name != null && name.isNotEmpty() && name.length <= 256 &&
            name.all { it.isLetterOrDigit() || it == '.' || it == '_' }

    override fun forceStopPackage(packageName: String?): Boolean {
        if (!isValidPackageName(packageName)) return false
        return try {
            // 服务本身以 shell(2000) 身份运行，am force-stop 有权结束任意普通应用任务
            val proc = Runtime.getRuntime().exec(arrayOf("am", "force-stop", packageName))
            val exit = proc.waitFor()
            Log.i(TAG, "am force-stop $packageName exit=$exit")
            exit == 0
        } catch (e: Exception) {
            Log.e(TAG, "forceStopPackage failed: $packageName", e)
            false
        }
    }

    /**
     * 在指定虚拟屏上启动应用。
     *
     * 正解是 `am start --display N`（等价 adb shell am start）：am 以 shell(2000)
     * 运行，ATMS 收到 callingPackage=com.android.shell 与 uid 匹配，能通过
     * assertPackageMatchesCallingUid；uid 2000 同时是虚拟屏 owner，
     * "Permission Denial ... with launchDisplayId" 检查同样放行。
     *
     * 不能走 ContextImpl.startActivity：Android 14+ 的
     * createPackageContext(CONTEXT_IGNORE_SECURITY) 会保留原 context 的
     * basePackageName（npc.bug.launcher），与 uid 2000 不符必被拒——即使
     * ctx.packageName 显示 com.android.shell 也一样。
     */
    override fun launchApp(packageName: String?, displayId: Int): Boolean {
        if (packageName.isNullOrEmpty() || displayId < 0) return false
        return try {
            val launchIntent = resolveLaunchIntent(packageName) ?: return false

            if (amStart(launchIntent, displayId)) {
                Log.i(TAG, "launched $packageName on display $displayId (am start as shell uid)")
                return true
            }
            Log.w(TAG, "am start failed, falling back to context startActivity")

            // 兜底：root(uid 0) 场景下 assertPackageMatchesCallingUid 直接豁免，
            // Context.startActivity 可行；shell uid 场景则必然失败（保留诊断价值）
            val intent = launchIntent
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            intent.putExtra("pico.vr.position", "near")
            val options = ActivityOptions.makeBasic()
            options.setLaunchDisplayId(displayId)
            val bundle = options.toBundle()
            val started = listOfNotNull(shellCtx, context, sysCtx).any { ctx ->
                runCatching {
                    ctx.startActivity(intent, bundle)
                }.onFailure { e ->
                    Log.w(TAG, "startActivity via ${ctx.packageName} failed", e)
                }.isSuccess
            }
            if (started) Log.i(TAG, "launched $packageName on display $displayId (context)")
            started
        } catch (e: Throwable) {
            Log.e(TAG, "launchApp failed: $packageName on display $displayId", e)
            false
        }
    }

    /**
     * 空间截屏通道（PICO OS 6）阶段 1/3：
     * 普通 am start（不带 --display）启动应用 → 系统自动创建 windowContainer；
     * 轮询 spatial_container 服务，按包名找到进入可见状态的 containerId。
     */
    override fun openSpatialContainer(packageName: String?): Int {
        if (packageName.isNullOrEmpty()) return -1
        return try {
            Log.i(TAG, "=== spatial containers before launch ===\n${SpatialCaptureBridge.dumpContainers()}")

            val launchIntent = resolveLaunchIntent(packageName) ?: return -1
            if (!amStart(launchIntent, null)) {
                Log.e(TAG, "spatial capture: am start failed for $packageName")
                return -1
            }
            SpatialCaptureBridge.waitForContainer(packageName)
        } catch (e: Throwable) {
            Log.e(TAG, "openSpatialContainer failed: $packageName", e)
            -1
        }
    }

    /** 各容器真实窗口几何：containerId → [left, top, width, height, density] */
    private val containerGeometry = ConcurrentHashMap<Int, IntArray>()

    /** 通过 visibility 接口隐藏的真窗集合（停止捕获时恢复） */
    private val hiddenByVisibility = ConcurrentHashMap<Int, Boolean>()

    override fun getContainerGeometry(containerId: Int): String? {
        val geo = SpatialCaptureBridge.getContainerGeometry(containerId) ?: return null
        containerGeometry[containerId] = geo
        return org.json.JSONObject()
            .put("left", geo[0])
            .put("top", geo[1])
            .put("width", geo[2])
            .put("height", geo[3])
            .put("density", geo[4])
            .toString()
    }

    /** 本服务包名对应的启动台容器 id（把输入焦点还给启动台用） */
    private fun launcherContainerId(): Int =
        SpatialCaptureBridge.listContainers(false)
            .firstOrNull { it.packageName == context.packageName && it.visible }?.id ?: -1

    /** 把输入焦点从嵌入应用容器还给启动台（避免启动台被顶到后台） */
    private fun refocusLauncher() {
        val launcherId = launcherContainerId()
        if (launcherId >= 0) {
            val ok = SpatialCaptureBridge.setFocus(launcherId)
            Log.i(TAG, "refocus launcher container=$launcherId ok=$ok")
        } else {
            Log.w(TAG, "refocusLauncher: launcher container not found")
        }
    }

    /**
     * 运行时开关（Settings.Global，adb 可改、免重装）：
     *  - launcher_embed_hide_real_window：捕获后隐藏真窗（visibility→alpha）。
     *    默认 0：真窗隐藏会导致部分固件停渲染→捕获黑屏。
     *  - launcher_embed_refocus_launcher：捕获/注入后把焦点归还启动台。
     *    默认 0：应用失焦可能同样触发停渲染→黑屏。
     * 排查命令：
     *  adb shell settings put global launcher_embed_refocus_launcher 1
     */
    private fun flag(name: String): Boolean = try {
        android.provider.Settings.Global.getInt(context.contentResolver, name, 0) == 1
    } catch (_: Throwable) {
        false
    }

    /**
     * 空间截屏通道 阶段 3/3：对已就绪容器发起持续捕获。
     * hideRealWindow=true 且开关 launcher_embed_hide_real_window=1 时隐藏真窗：
     *  1. setSpatialContainerVisibility(false)（PICO 官方接口，shell 有
     *     MANAGE_ACTIVITY_TASKS 权限；风险：部分固件上容器不可见会停渲染→黑屏）；
     *  2. 回退 SurfaceControl.setAlpha(0)（需 mWindowMap 命中 IWindow token，
     *     taskInfo token 大概率 miss，保留诊断价值）。
     * 焦点归还启动台由开关 launcher_embed_refocus_launcher 控制（默认关闭）。
     */
    override fun attachSpatialCapture(
        packageName: String?,
        containerId: Int,
        surface: Surface?,
        hideRealWindow: Boolean
    ): Boolean {
        if (packageName.isNullOrEmpty() || surface == null || containerId < 0) return false
        return try {
            activeCaptureContainer = containerId
            if (!SpatialCaptureBridge.startCapture(packageName, surface, containerId, onFinished = { endedId ->
                    // 只处理当前会话：旧回调的 -2001（被新会话顶替）忽略
                    if (endedId != activeCaptureContainer) {
                        Log.i(TAG, "ignore stale capture end callback id=$endedId active=$activeCaptureContainer")
                        return@startCapture
                    }
                    // 容器被销毁/应用崩溃/会话被顶替：通知启动台清理本地状态
                    activeCaptureContainer = -1
                    Log.i(TAG, "capture ended by system, notify listener container=$endedId")
                    runCatching { captureListener?.onCaptureEnded(endedId) }
                        .onFailure { Log.w(TAG, "onCaptureEnded callback failed", it) }
                })) {
                Log.e(TAG, "spatial capture: startCapture rejected for container=$containerId")
                activeCaptureContainer = -1
                return false
            }

            if (hideRealWindow && flag("launcher_embed_hide_real_window")) {
                // 路 1：官方可见性接口。真窗从视野消失；捕获是否继续渲染需实测，
                // 黑屏/冻结则关闭开关重开窗口。
                if (SpatialCaptureBridge.setVisibility(containerId, false)) {
                    hiddenByVisibility[containerId] = true
                } else {
                    // 路 2：SurfaceControl alpha=0 让真窗在空间合成器里透明，
                    // 应用继续渲染（捕获读渲染缓冲，不受 alpha 影响）。
                    val hiddenByAlpha = SpatialCaptureBridge.hideContainerSurface(containerId)
                    Log.i(TAG, "hide real window via alpha=0: ok=$hiddenByAlpha")
                }
            }

            // 焦点归还启动台（开关控制，默认关）：am start 后系统焦点在应用容器上，
            // 全沉浸模式下启动台会被顶到后台；但应用失焦可能停渲染导致黑屏。
            if (flag("launcher_embed_refocus_launcher")) {
                refocusLauncher()
            }

            Log.i(TAG, "spatial capture attached: pkg=$packageName container=$containerId " +
                "hide=${flag("launcher_embed_hide_real_window")} refocus=${flag("launcher_embed_refocus_launcher")}")
            true
        } catch (e: Throwable) {
            Log.e(TAG, "attachSpatialCapture failed: $packageName container=$containerId", e)
            false
        }
    }

    override fun setContainerVisibility(containerId: Int, visible: Boolean): Boolean =
        SpatialCaptureBridge.setVisibility(containerId, visible)

    /** 接口协议握手：客户端校验服务端代码版本（防旧进程 + 新接口静默错位） */
    override fun protocolVersion(): Int = ShizukuHelper.PROTOCOL_VERSION

    override fun stopSpatialCapture(containerId: Int) {
        if (containerId < 0) return
        try {
            // 恢复真窗可见性（visibility/alpha）、复位锚点，再结束捕获
            SpatialCaptureBridge.restoreContainerSurface(containerId)
            val wasHidden = hiddenByVisibility.remove(containerId) == true
            if (wasHidden) SpatialCaptureBridge.setVisibility(containerId, true)
            SpatialCaptureBridge.resetPlacement(containerId)
            SpatialCaptureBridge.stopCapture()
            containerGeometry.remove(containerId)
            gestureDownTimes.remove(containerId)
            if (activeCaptureContainer == containerId) activeCaptureContainer = -1
            Log.i(TAG, "spatial capture stopped: container=$containerId")
        } catch (e: Throwable) {
            Log.e(TAG, "stopSpatialCapture failed: container=$containerId", e)
        }
    }

    override fun resizeSpatialContainer(containerId: Int, w: Int, h: Int, d: Int): Boolean =
        SpatialCaptureBridge.resizeContainer(containerId, w, h, d)

    override fun setSpatialCaptureListener(listener: ISpatialCaptureListener?) {
        captureListener = listener
        Log.i(TAG, "capture listener registered: ${listener != null}")
    }

    // ====================================================================
    // 输入注入（与 `adb shell input` 同路径：uid 2000 持有 INJECT_EVENTS）
    // ====================================================================

    /** 各容器当前手势的 downTime（单指；UP/CANCEL 后清除） */
    private val gestureDownTimes = ConcurrentHashMap<Int, Long>()

    private val inputManager: Any? by lazy {
        runCatching {
            Class.forName("android.hardware.input.InputManager")
                .getMethod("getInstance").invoke(null)
        }.onFailure { Log.e(TAG, "InputManager.getInstance failed", it) }
            .getOrNull()
    }

    /** 注入单个 InputEvent，ASYNC 模式不等待目标窗口消费 */
    private fun injectEvent(event: android.view.InputEvent): Boolean {
        val im = inputManager ?: return false
        return try {
            val m = im.javaClass.getMethod(
                "injectInputEvent",
                android.view.InputEvent::class.java,
                Int::class.javaPrimitiveType
            )
            // INJECT_INPUT_EVENT_MODE_ASYNC = 0
            m.invoke(im, event, 0)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "injectInputEvent failed", e)
            false
        }
    }

    override fun injectSpatialTouch(containerId: Int, action: Int, x: Float, y: Float): Boolean {
        if (containerId < 0) return false
        return try {
            // DOWN 时先把空间焦点切到目标容器（否则事件可能仍派给启动台），
            // 并记录本手势起始时间。
            val now = android.os.SystemClock.uptimeMillis()
            val downTime = if (action == android.view.MotionEvent.ACTION_DOWN) {
                SpatialCaptureBridge.setFocus(containerId)
                gestureDownTimes[containerId] = now
                now
            } else {
                gestureDownTimes[containerId] ?: now
            }
            if (action == android.view.MotionEvent.ACTION_UP ||
                action == android.view.MotionEvent.ACTION_CANCEL
            ) {
                gestureDownTimes.remove(containerId)
            }

            // 坐标系换算：传入的 (x,y) 是窗口本地像素坐标（与捕获缓冲一致）。
            // display 0 的注入坐标以显示器原点计，需加上窗口 bounds 偏移；
            // 无几何信息（旧会话）时假定窗口贴原点，直接用本地坐标。
            val geo = containerGeometry[containerId]
            val dx = geo?.get(0)?.toFloat() ?: 0f
            val dy = geo?.get(1)?.toFloat() ?: 0f

            // 空间 2D 窗口挂载在默认显示器 0；12 参 obtain 后用隐藏
            // setDisplayId 指定（与 WorldSpace InjectEvent 同款反射）。
            // 12 参 obtain 的 source 默认 SOURCE_TOUCHSCREEN
            val ev = android.view.MotionEvent.obtain(
                downTime, now, action, x + dx, y + dy,
                1f, 1f,        // pressure, size
                0,             // metaState
                1f, 1f,        // xPrecision, yPrecision
                0,             // deviceId (virtual)
                0              // edgeFlags
            )
            runCatching {
                android.view.MotionEvent::class.java
                    .getMethod("setDisplayId", Int::class.javaPrimitiveType)
                    .invoke(ev, 0)
            }
            val ok = injectEvent(ev)
            // 手势结束后把焦点还给启动台（开关控制，默认关——应用失焦可能停渲染）
            if (ok && (action == android.view.MotionEvent.ACTION_UP ||
                action == android.view.MotionEvent.ACTION_CANCEL)
            ) {
                if (flag("launcher_embed_refocus_launcher")) refocusLauncher()
            }
            ok
        } catch (e: Throwable) {
            Log.e(TAG, "injectSpatialTouch failed action=$action ($x,$y)", e)
            false
        }
    }

    override fun injectSpatialKey(containerId: Int, keyCode: Int): Boolean {
        if (containerId < 0) return false
        SpatialCaptureBridge.setFocus(containerId)
        val now = android.os.SystemClock.uptimeMillis()
        val allOk = intArrayOf(
            android.view.KeyEvent.ACTION_DOWN,
            android.view.KeyEvent.ACTION_UP
        ).all { action ->
            val ev = android.view.KeyEvent(
                now, now, action, keyCode, 0, 0, 0, 0,
                android.view.KeyEvent.FLAG_FROM_SYSTEM,
                android.view.InputDevice.SOURCE_KEYBOARD
            )
            // KeyEvent 无公开 displayId 构造，走隐藏 setDisplayId（debuggable 进程豁免）
            runCatching {
                android.view.KeyEvent::class.java
                    .getMethod("setDisplayId", Int::class.javaPrimitiveType)
                    .invoke(ev, 0)
            }
            val ok = injectEvent(ev)
            if (action == android.view.KeyEvent.ACTION_DOWN) {
                try { Thread.sleep(20) } catch (_: Exception) {}
            }
            ok
        }
        // 注入完成把焦点还给启动台（开关控制，默认关）
        if (allOk && flag("launcher_embed_refocus_launcher")) refocusLauncher()
        return allOk
    }

    /** 解析应用启动 Intent（shell 包上下文优先，失败回落服务 context） */
    private fun resolveLaunchIntent(packageName: String) =
        (shellCtx ?: context).packageManager.getLaunchIntentForPackage(packageName)
            ?: context.packageManager.getLaunchIntentForPackage(packageName)
            ?: run {
                Log.e(TAG, "no launch intent for $packageName")
                null
            }

    /**
     * 执行 `am start`（exec 数组形式不经 shell，无注入风险）。
     * @param displayId null 时在默认显示器启动（空间截屏路线，系统自行创建容器）；
     *                  非 null 时加 `--display N`（虚拟屏路线）。
     * @return exit code 为 0 且输出无 Error 视为成功
     */
    private fun amStart(launchIntent: Intent, displayId: Int?): Boolean {
        val cn = launchIntent.component
        val targetPkg = launchIntent.`package`
        if (cn == null && targetPkg.isNullOrEmpty()) {
            Log.e(TAG, "amStart: no component/package in launch intent")
            return false
        }
        val cmd = mutableListOf("am", "start")
        if (displayId != null) cmd += listOf("--display", displayId.toString())
        if (cn != null) {
            cmd += listOf("-n", cn.flattenToString())
        } else {
            cmd += listOf("-p", targetPkg!!)
        }
        // am start 没有单独的 --activity-new-task 选项，flags 统一走 -f 十六进制：
        // FLAG_ACTIVITY_NEW_TASK(0x10000000)；虚拟屏路线额外 MULTIPLE_TASK(0x08000000)
        cmd += listOf("-f", if (displayId != null) "0x18000000" else "0x10000000")
        return try {
            val proc = Runtime.getRuntime().exec(cmd.toTypedArray())
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            val err = proc.errorStream.bufferedReader().use { it.readText() }
            val exit = proc.waitFor()
            Log.i(TAG, "am start display=$displayId exit=$exit out=$out err=$err")
            exit == 0 && !out.contains("Error") && !err.contains("Error")
        } catch (e: Exception) {
            Log.e(TAG, "am start exec failed", e)
            false
        }
    }
}
