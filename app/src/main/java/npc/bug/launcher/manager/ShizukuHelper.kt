package npc.bug.launcher.manager

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Shizuku 工具类：检测状态、请求权限，并通过官方 UserService 机制
 * （[Shizuku.bindUserService]）绑定以 shell(2000)/root(0) uid 运行的
 * [ShizukuVDService]。
 *
 * 为什么不用 newProcess + LocalSocket：
 *   PICO OS 6（Android 14+）SELinux 策略明确禁止 untrusted_app 对 shell 域
 *   unix_stream_socket 的 connectto（实测 avc denied, permissive=0）。
 *   而 app -> shell 的 binder 调用是放行的（Shizuku 自身通道就是 binder），
 *   Surface 等 Parcelable 由 binder 原生跨进程序列化，无需手写 Parcel。
 *
 * 兜底链路：
 *   1. ADB 启动的持久 [ShellVDHelper]（LocalSocket；仅在放行 socket 的 ROM 可用）
 *   2. Shizuku UserService（binder，本机实测可用路径）
 *   3. Direct createVirtualDisplay（旧 Android / root）
 */
object ShizukuHelper {

    private const val TAG = "ShizukuHelper"
    private const val PERMISSION_REQUEST_CODE = 1001

    /** UserService 冷启动（app_process + ART）通常 1~5s；超过 12s 基本是引导崩溃 */
    private const val BIND_TIMEOUT_MS = 12_000L

    /**
     * 绑定失败后的冷却：部分固件（如 Play 版 Shizuku v11）bindUserService 必然超时，
     * 每轮要耗掉 ~27s（2 次尝试 + logcat）。冷却期内 getService 立即返回 null，
     * 避免"启动台内打开"长时间卡在"正在启动"。设置页测试按钮可用 forceRetry 绕过。
     */
    private const val BIND_FAIL_COOLDOWN_MS = 60_000L

    @Volatile
    private var lastBindFailAt = 0L

    /**
     * 服务接口/行为变更时 +1：强制 Shizuku 重启旧的 :vd 进程，
     * 避免同 versionCode 重装后仍连着缺新方法的旧实例。
     * v2：建屏改用 com.android.shell 包上下文（修复 packageName must match the calling uid）。
     * v3：shellContext 改从 app context 派生（修复 binder 线程无 Looper 时 systemMain 崩溃）。
     * v4：launchApp 改用 am start --display（修复 startActivity callingPackage 与 uid 不符被拒）。
     * v5：am start flags 改用 -f 0x18000000（--activity-new-task 不是合法选项，exit=255）。
     * v6：VirtualDisplay flags 改用 PICO/Android16 新位值（TRUSTED=0x400 等），
     *     旧位值会误建成 AUTO_MIRROR 镜像屏导致嵌入画面全黑。
     * v7：追加 SHOULD_SHOW_SYSTEM_DECORATIONS(0x200)，修正虚拟屏窗口 frame 0x0/alpha 0。
     * v8：flags 对齐 VoyageOS 0x650b（含 OWN_FOCUS 0x4000），去 SYS_DECOR/SUPPORTS_TOUCH。
     * v9：在 0x650b 基础上加回 SUPPORTS_TOUCH(0x40) = 0x654b（嵌入画面已确认点亮）。
     * v10：去掉 PUBLIC(0x1) = 0x654a。PUBLIC 屏会被 PICO 空间合成器整场景镜像，
     *     导致嵌入窗口显示系统画面而非应用内容。（实测 v10 仍镜像，PUBLIC 非根因）
     * v11：flags 回 0x654b；建屏 config 不带 surface，拿到 VirtualDisplay 后再
     *     setSurface（对齐 VoyageOS 时序）——避免 PICO 把建屏时带 surface 的屏
     *     注册为场景输出。（实测 v11 仍镜像，时序非根因）
     * v12：加 OWN_DISPLAY_GROUP(0x800) = 0x6d4b。疑 PICO 按默认 display group
     *     做整场景镜像，独立分组脱离。（实测仍镜像，分组非根因）
     * v13：去 PUBLIC(0x1)+PRESENTATION(0x2) = 0x6548，改 PRIVATE 屏。
     *     dumpsys window 实锤镜像根因：com.pico.xr.openxr_runtime 会向
     *     我们的虚拟屏添加全屏"场景窗口"（ty=PRESENTATION，铺满 1080x720，
     *     占据 mCurrentFocus/mObscuringWindow），把应用窗口整个盖住 ——
     *     嵌入窗口看到的是整个空间场景。对照 PICO 自家 scenarioprovider
     *     的 PRIVATE 屏（无 PUBLIC/PRESENTATION）没有该窗口。
     *     v10 已证仅去 PUBLIC 不够（当时保留 PRESENTATION 仍镜像），
     *     本版连 PRESENTATION 一起去掉做决定性对照。
     * v14：PRIVATE 屏上应用窗口仍黑屏——VDProbe 一帧未收到，实锤 PICO OS 6
     *     2D 应用经 PXR-HWUI 直连空间合成器、永不渲染到 VD layerStack，
     *     VD 直采路线终结。转向系统空间服务：startSpatialCapture/
     *     stopSpatialCapture（screen_capture_service 对 windowContainer 投屏）。
     */
    private const val SERVICE_SCHEMA = 16 // 15: AIDL 拆分 openSpatialContainer/getContainerGeometry/attachSpatialCapture; 16: 加 protocolVersion 握手

    /**
     * 接口协议版本（与 AIDL 末尾 protocolVersion() 对应）。
     * AIDL 方法断代（增删改）时必须同步 bump。客户端与服务端不一致 =
     * 服务端跑旧 dex（Shizuku 复用旧进程），方法序号错位、调用静默失败。
     */
    const val PROTOCOL_VERSION = 16

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var service: IVirtualDisplayService? = null
    private var lastArgs: Shizuku.UserServiceArgs? = null
    private var lastConnection: ServiceConnection? = null
    private val bindLock = Any()

    /** Shizuku 是否运行中且已授权 */
    fun isAvailable(): Boolean {
        return try {
            Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    /** Shizuku 是否运行（但不一定有权限） */
    fun isRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Exception) {
            false
        }
    }

    /** 请求 Shizuku 权限（触发系统对话框） */
    fun requestPermission() {
        try {
            if (Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
            ) {
                Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
            }
        } catch (e: Exception) {
            Log.e(TAG, "requestPermission failed", e)
        }
    }

    /** 已绑定且 binder 存活时直接返回，否则 null */
    fun peekService(): IVirtualDisplayService? {
        val s = service ?: return null
        return if (s.asBinder().pingBinder()) s else {
            service = null
            null
        }
    }

    /**
     * 阻塞获取 UserService（**必须在 IO/后台线程调用**）：
     * 已绑定直接复用；未绑定则发起 bindUserService 并等待 onServiceConnected。
     *
     * @param forceRetry 跳过失败冷却（设置页测试按钮使用，用户可能已重启/升级 Shizuku）
     */
    fun getService(context: Context, forceRetry: Boolean = false): IVirtualDisplayService? {
        peekService()?.let { return it }
        if (!isAvailable()) {
            Log.w(TAG, "Shizuku not available (running=${isRunning()})")
            return null
        }
        if (!forceRetry) {
            val failAt = lastBindFailAt
            if (failAt != 0L && System.currentTimeMillis() - failAt < BIND_FAIL_COOLDOWN_MS) {
                Log.w(TAG, "user service bind in failure cooldown, skip (use forceRetry to retry)")
                return null
            }
        }
        return synchronized(bindLock) {
            peekService()?.let { return@synchronized it }
            if (!forceRetry) {
                val failAt = lastBindFailAt
                if (failAt != 0L && System.currentTimeMillis() - failAt < BIND_FAIL_COOLDOWN_MS) {
                    return@synchronized null
                }
            }
            bindUserService(context.applicationContext)
        }
    }

    /** Shizuku server 版本号（用于诊断 ROM 兼容问题） */
    fun serverVersion(): Int = runCatching { Shizuku.getVersion() }.getOrDefault(-1)

    /** Shizuku server 运行 uid（2000=adb shell，0=root） */
    fun serverUid(): Int = runCatching { Shizuku.getUid() }.getOrDefault(-1)

    private fun buildArgs(appContext: Context): Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(
            ComponentName(appContext.packageName, ShizukuVDService::class.java.name)
        )
            .daemon(false) // 启动台退出后服务进程随之销毁，自动释放全部虚拟屏
            .processNameSuffix("vd")
            .version(serviceVersion(appContext) + SERVICE_SCHEMA) // 版本变化时 Shizuku 自动重启旧进程
            .debuggable(isDebuggable(appContext))

    private fun bindUserService(appContext: Context): IVirtualDisplayService? {
        val args = buildArgs(appContext)
        Log.i(
            TAG,
            "bindUserService: shizukuVersion=${serverVersion()} serverUid=${serverUid()} " +
                "svcVersion=${serviceVersion(appContext)} debuggable=${isDebuggable(appContext)}"
        )

        // 最多尝试 2 轮：首轮超时往往是 Shizuku server 残留了同名进程的启动记录，
        // unbind(removeService=true) 清掉记录后第二轮通常即可成功。
        repeat(2) { attempt ->
            val conn = VdServiceConnection { deadBinder ->
                Log.w(TAG, "user service binder died, dropping cached service")
                service?.let { if (it.asBinder() === deadBinder) service = null }
                unbindAfterDeath(args, lastConnection)
            }
            lastArgs = args
            lastConnection = conn

            // bindUserService 内部要创建主线程 Handler 的 ServiceConnection，统一在主线程发起
            val posted = CountDownLatch(1)
            mainHandler.post {
                try {
                    Shizuku.bindUserService(args, conn)
                    Log.i(TAG, "bindUserService requested (attempt ${attempt + 1})")
                } catch (e: Throwable) {
                    Log.e(TAG, "bindUserService invoke failed", e)
                    conn.latch.countDown()
                }
                posted.countDown()
            }
            posted.await(2, TimeUnit.SECONDS)

            val connected = conn.latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            val svc = conn.ready
            if (connected && svc != null) {
                service = svc
                lastBindFailAt = 0L
                val uid = runCatching { svc.uid }.getOrDefault(-1)
                Log.i(TAG, "user service ready, remote uid=$uid")
                if (uid != 2000 && uid != 0) {
                    Log.w(TAG, "user service uid=$uid is not shell(2000)/root(0), VD may fail")
                }
                return svc
            }

            Log.e(TAG, "bind user service failed/timedout (attempt ${attempt + 1})")
            // 关键诊断：特权进程（:vd）的崩溃只写在系统日志里，app 自身看不到。
            // newProcess 在本机已验证可执行，借它以 shell 身份把相关日志捞回来。
            dumpRemoteLogcat()
            unbindAfterDeath(args, conn)
            if (attempt == 0) {
                try { Thread.sleep(1_500) } catch (_: InterruptedException) {
                    lastBindFailAt = System.currentTimeMillis()
                    return null
                }
            }
        }
        lastBindFailAt = System.currentTimeMillis()
        Log.w(TAG, "bind failed, entering ${BIND_FAIL_COOLDOWN_MS / 1000}s cooldown")
        return null
    }

    /**
     * 以 shell 身份执行 `logcat -d`，过滤出 Shizuku/UserService/SELinux 相关行写回
     * 本进程日志。特权服务进程启动即崩溃时（ClassNotFound/SELinux 拒绝/引导异常），
     * 堆栈只会出现在系统缓冲区。
     */
    private fun dumpRemoteLogcat() {
        var remote: IShizukuService? = null
        var pfdOut: ParcelFileDescriptor? = null
        try {
            remote = IShizukuService.Stub.asInterface(Shizuku.getBinder()) ?: return
            val proc = remote.newProcess(arrayOf("logcat", "-d", "-t", "2000"), null, null)
            pfdOut = proc.inputStream
            val text = FileInputStream(pfdOut.fileDescriptor).bufferedReader().use { it.readText() }
            runCatching { proc.destroy() }

            val keywords = listOf(
                "shizuku", "userservice", "app_process", "androidruntime", "fatal",
                "classnotfound", "noclassdeffound", "instantiation", "denied",
                "npc.bug.launcher", ":vd"
            )
            val hits = text.lineSequence()
                .filter { line -> keywords.any { line.contains(it, ignoreCase = true) } }
                .filterNot { it.contains("ShizukuHelper") } // 排除本进程自己的刷屏
                .toList()
                .takeLast(80)
            if (hits.isEmpty()) {
                Log.w(TAG, "remote logcat: no Shizuku/UserService related lines found")
            } else {
                Log.w(TAG, "===== remote logcat filtered (${hits.size} lines) =====")
                hits.forEach { Log.w(TAG, "remote| $it") }
                Log.w(TAG, "===== end remote logcat =====")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "dumpRemoteLogcat failed", e)
        } finally {
            runCatching { pfdOut?.close() }
        }
    }

    /** 服务死亡/超时时清理 Shizuku 侧记录（removeService=true） */
    private fun unbindAfterDeath(
        args: Shizuku.UserServiceArgs,
        conn: ServiceConnection?
    ) {
        if (conn == null) return
        mainHandler.post {
            try {
                Shizuku.unbindUserService(args, conn, true)
            } catch (_: Throwable) {}
        }
        if (lastConnection === conn) lastConnection = null
    }

    private fun serviceVersion(context: Context): Int = try {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
    } catch (_: Exception) {
        1
    }

    private fun isDebuggable(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /**
     * ServiceConnection + DeathRecipient：
     * onServiceConnected 收到的 IBinder 即 [ShizukuVDService] 实例。
     */
    private class VdServiceConnection(
        private val onDead: (IBinder) -> Unit
    ) : ServiceConnection, IBinder.DeathRecipient {

        val latch = CountDownLatch(1)

        @Volatile
        var ready: IVirtualDisplayService? = null

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            Log.i(TAG, "onServiceConnected: $name")
            if (service != null) {
                ready = IVirtualDisplayService.Stub.asInterface(service)
                try {
                    service.linkToDeath(this, 0)
                } catch (_: Exception) {}
            }
            latch.countDown()
        }

        override fun onNullBinding(name: ComponentName?) {
            Log.e(TAG, "onNullBinding: $name")
            latch.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "onServiceDisconnected: $name")
        }

        override fun binderDied() {
            ready?.asBinder()?.let(onDead)
        }
    }
}
