package npc.bug.launcher.manager

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Parcel
import android.util.Log
import android.view.Surface
import android.widget.Toast
import dagger.hilt.android.qualifiers.ApplicationContext
import moe.shizuku.server.IShizukuService
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 特权 VirtualDisplay 管理器：在 shell/root uid 进程中创建可启动 Activity 的
 * 虚拟屏，把目标应用渲染进启动台窗口。
 *
 * 三条通道（按优先级自动降级）：
 *  1. ADB：用户电脑执行一次命令启动持久 [ShellVDHelper]，LocalSocket 通信。
 *     注意 PICO OS 6 / Android 14+ 的 SELinux 禁止 untrusted_app -> shell
 *     unix_stream_socket 的 connectto，该通道在这类固件上会被直接跳过。
 *  2. Shizuku：[ShizukuHelper] 绑定 [ShizukuVDService]（UserService），走 binder
 *     AIDL 创建/绑定/释放虚拟屏（SELinux 放行 binder，本机实测可用）。
 *  3. Direct：本进程直接 createVirtualDisplay（仅旧 Android / root 设备可行）。
 */
@Singleton
class EmbeddedAppManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val packageManager: PackageManager
) {
    companion object {
        private const val TAG = "EmbeddedAppManager"

        /** 虚拟屏分辨率（3:2）。SurfaceTexture 缓冲需对齐此值，保证画面 1:1 铺满 */
        const val DISPLAY_WIDTH = 1080
        const val DISPLAY_HEIGHT = 720
        private const val DISPLAY_DENSITY = 320

        /**
         * 空间捕获内容的窗口坐标系尺寸（2D 应用窗口实测逻辑分辨率）。
         * 捕获流按 SurfaceTexture 缓冲尺寸渲染，注入触摸坐标也以此为目标空间，
         * 保证 1:1 映射（UI 侧按 center-crop 反算）。
         */
        const val CAPTURE_WIDTH = 1080
        const val CAPTURE_HEIGHT = 1920
        private const val SOCKET_NAME = "launcher_shell_vd"
    }

    /** 当前窗口使用的特权通道 */
    private enum class Backend {
        SOCKET,       // ADB app_process + LocalSocket
        AIDL,         // Shizuku：VirtualDisplay 路线
        SPATIAL,      // Shizuku：空间 windowContainer + screen_capture_service
        DIRECT        // 本进程直建 VD
    }

    private data class WindowConn(
        val displayId: Int,
        val backend: Backend,
        var directVD: android.hardware.display.VirtualDisplay? = null,
        val aidl: IVirtualDisplayService? = null,
        // SOCKET 通道
        val socket: LocalSocket? = null,
        val out: PrintWriter? = null,
        val reader: BufferedReader? = null
    )

    /**
     * SELinux 已明确拒绝 app->shell 的 abstract socket 连接（"Permission denied"），
     * 进程生命周期内不再重试该通道，避免每次启动刷 10 秒 AVC 日志。
     */
    @Volatile
    private var socketBlockedBySELinux = false

    private val windows = java.util.concurrent.ConcurrentHashMap<String, WindowConn>()
    private val displayIds = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * 远端捕获会话被动结束（应用崩溃/容器被系统销毁）时发出对应包名，
     * ViewModel 收集后移除嵌入卡片。
     */
    val endedPackages = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** 应用→服务的捕获事件回调（binder 死亡时随旧服务一起失效，新服务会重新注册） */
    private val captureListener = object : ISpatialCaptureListener.Stub() {
        override fun onCaptureEnded(containerId: Int) {
            val pkg = windows.entries.firstOrNull {
                it.value.backend == Backend.SPATIAL && it.value.displayId == containerId
            }?.key ?: return
            Log.i(TAG, "spatial capture ended remotely: pkg=$pkg container=$containerId")
            windows.remove(pkg)
            displayIds.remove(pkg)
            endedPackages.tryEmit(pkg)
        }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val ioExecutor = java.util.concurrent.Executors.newCachedThreadPool { r ->
        Thread(r, "VD-IO").apply { isDaemon = true }
    }

    /**
     * 主入口（异步）：通过 shell helper 创建 VirtualDisplay 并启动目标应用。
     * @param surface TextureView 的 Surface(SurfaceTexture) 或 SurfaceView 的 holder.surface
     * @param onGeometry 容器几何就绪回调（主线程）：窗口真实像素尺寸与 density，
     *   调用方需在此设置捕获缓冲尺寸与显示矩阵，返回后才开始捕获。
     */
    fun launchOnVirtualDisplay(
        packageName: String,
        surface: Surface,
        onGeometry: (width: Int, height: Int, density: Int) -> Unit = { _, _, _ -> },
        onResult: (Boolean) -> Unit = {}
    ) {
        Log.d(TAG, "launchOnVirtualDisplay: $packageName")
        removeDisplay(packageName)

        if (!surface.isValid) {
            Log.e(TAG, "Surface not valid")
            onResult(false)
            return
        }

        ioExecutor.execute {
            val ok = doLaunch(packageName, surface, onGeometry)
            mainHandler.post { onResult(ok) }
        }
    }

    private fun doLaunch(
        packageName: String,
        surface: Surface,
        onGeometry: (Int, Int, Int) -> Unit
    ): Boolean {
        // 1. ADB 持久 shell 服务（LocalSocket）— SELinux 已判定拦截时直接跳过
        if (!socketBlockedBySELinux) {
            val conn = connectToShellService(packageName)
            if (conn != null) {
                sendSurfaceToService(conn, packageName, surface)
                val ok = launchAppOnDisplay(packageName, conn.displayId)
                if (ok) {
                    displayIds[packageName] = conn.displayId
                    Log.i(TAG, "$packageName launched via ADB shell service, displayId=${conn.displayId}")
                    return true
                }
                closeWindow(packageName)
                return false
            }
        }

        // 2. Shizuku UserService（binder AIDL）
        if (ShizukuHelper.isAvailable()) {
            Log.i(TAG, "trying Shizuku UserService (binder)")
            val svc = ShizukuHelper.getService(context)
            if (svc != null) {
                // 2b. 协议握手：服务端必须是新代码（AIDL 断代后旧进程会静默错位）
                val proto = try { svc.protocolVersion() } catch (e: Throwable) { -1 }
                if (proto != ShizukuHelper.PROTOCOL_VERSION) {
                    Log.e(
                        TAG, "service protocol mismatch: client=${ShizukuHelper.PROTOCOL_VERSION} " +
                            "service=$proto —— Shizuku 复用了旧 :vd 进程（旧 dex），" +
                            "需 adb uninstall + reinstall（卸载会杀掉旧服务进程）或重启 Shizuku"
                    )
                } else
                // 2a. 空间截屏通道（PICO OS 6 首选）：应用正常启动为系统
                //     windowContainer，由 screen_capture_service 把容器画面持续
                //     合成进 surface。实测 2D 应用窗口经 PXR-HWUI 直连空间合成器，
                //     不渲染到 VirtualDisplay layerStack，VD 路线拿不到内容。
                //
                //     三段流程：open（启动+等容器）→ getGeometry（真实窗口尺寸，
                //     回调 UI 调整捕获缓冲与显示矩阵）→ attach（开始捕获+隐藏
                //     真窗+焦点归还启动台）。
                {
                val containerId = try {
                    Log.i(TAG, "spatial: calling openSpatialContainer pkg=$packageName")
                    svc.openSpatialContainer(packageName).also {
                        Log.i(TAG, "spatial: openSpatialContainer -> $it")
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "aidl openSpatialContainer failed (service outdated? reinstall)", e)
                    -1
                }
                if (containerId >= 0) {
                    // 读容器真实几何：缓冲尺寸必须匹配窗口像素尺寸，否则
                    // 捕获画面被裁切、触摸坐标错位
                    val geo = try { svc.getContainerGeometry(containerId) } catch (e: Throwable) {
                        Log.w(TAG, "aidl getContainerGeometry failed", e); null
                    }
                    var cw = CAPTURE_WIDTH
                    var ch = CAPTURE_HEIGHT
                    if (geo != null) {
                        try {
                            val json = org.json.JSONObject(geo)
                            cw = json.optInt("width", CAPTURE_WIDTH)
                            ch = json.optInt("height", CAPTURE_HEIGHT)
                        } catch (_: Exception) {}
                    }
                    Log.i(TAG, "container $containerId geometry ${cw}x${ch}, " +
                        "sync surface buffer before capture")

                    // 通知 UI 调整 SurfaceTexture 缓冲与显示矩阵，完成后继续 attach。
                    // setDefaultBufferSize 影响的是后续入队缓冲，surface 引用不变，
                    // 无需重建 Surface。
                    val surfaceReady = java.util.concurrent.CountDownLatch(1)
                    mainHandler.post {
                        try {
                            onGeometry(cw, ch, 0)
                        } finally {
                            surfaceReady.countDown()
                        }
                    }
                    // 容器几何读取后到捕获开始间隔有限，超时兜底防止死等
                    if (!surfaceReady.await(3, java.util.concurrent.TimeUnit.SECONDS)) {
                        Log.w(TAG, "onGeometry callback timeout, attach anyway")
                    }

                    val attached = try {
                        svc.attachSpatialCapture(packageName, containerId, surface, /* hideRealWindow = */ true)
                    } catch (e: Throwable) {
                        Log.e(TAG, "aidl attachSpatialCapture failed", e)
                        false
                    }
                    if (attached) {
                        // 注册被动结束回调（服务每次新建实例后都重注一次，幂等）
                        runCatching { svc.setSpatialCaptureListener(captureListener) }
                            .onFailure { Log.w(TAG, "setSpatialCaptureListener failed", it) }
                        windows[packageName] = WindowConn(
                            displayId = containerId,
                            backend = Backend.SPATIAL,
                            aidl = svc
                        )
                        displayIds[packageName] = containerId
                        Log.i(TAG, "$packageName spatial capture started, containerId=$containerId")
                        return true
                    }
                    runCatching { svc.stopSpatialCapture(containerId) }
                }
                Log.w(TAG, "spatial capture failed, falling back to VirtualDisplay")
                } // end protocol-ok spatial branch

                // 2b. 虚拟屏通道（保底；部分旧系统/非 PICO 设备仍可用）
                val displayId = try {
                    svc.createVirtualDisplay(
                        packageName, surface,
                        DISPLAY_WIDTH, DISPLAY_HEIGHT, DISPLAY_DENSITY
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "aidl createVirtualDisplay failed", e)
                    -1
                }
                if (displayId >= 0) {
                    // startActivity 必须由 shell 服务进程发起：普通 App 无权在
                    // 非 owner 的 trusted 显示器上启动第三方 Activity（SecurityException）
                    val launched = try {
                        svc.launchApp(packageName, displayId)
                    } catch (e: Exception) {
                        Log.e(TAG, "aidl launchApp failed (service outdated? reinstall)", e)
                        false
                    }
                    if (launched) {
                        windows[packageName] = WindowConn(
                            displayId = displayId,
                            backend = Backend.AIDL,
                            aidl = svc
                        )
                        displayIds[packageName] = displayId
                        Log.i(TAG, "$packageName launched via Shizuku user service, displayId=$displayId")
                        return true
                    }
                    runCatching { svc.releaseVirtualDisplay(packageName) }
                } else {
                    Log.e(TAG, "Shizuku service created no virtual display")
                }
                closeWindow(packageName)
            } else {
                Log.e(TAG, "Shizuku authorized but user service unavailable")
            }
        }

        // 3. Direct fallback：旧 Android 或 root 设备
        Log.w(TAG, "trying direct createVirtualDisplay fallback")
        return tryDirectLaunch(packageName, surface)
    }

    // ====================================================================
    // Shell 服务通信
    // ====================================================================

    /** 连接到持久 shell 服务，发送 create_vd，返回连接 + displayId */
    private fun connectToShellService(packageName: String): WindowConn? {
        val socket = LocalSocket()
        try {
            socket.connect(LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
        } catch (e: java.io.IOException) {
            // SELinux connectto 被拒（untrusted_app -> shell）：错误信息为 "Permission denied"
            if (e.message?.contains("Permission denied", ignoreCase = true) == true) {
                Log.w(TAG, "abstract socket blocked by SELinux, socket channel disabled")
                socketBlockedBySELinux = true
            } else {
                Log.i(TAG, "shell service not running (${e.message})")
            }
            return null
        }

        return try {
            val out = PrintWriter(socket.outputStream, true)
            val reader = BufferedReader(InputStreamReader(socket.inputStream))

            // 等待 "ready"
            val readyLine = reader.readLine() ?: run {
                Log.e(TAG, "Shell service no response")
                closeQuietly(socket, out, reader)
                return null
            }
            val readyMsg = runCatching { JSONObject(readyLine) }.getOrNull()
            if (readyMsg?.optString("event") != "ready") {
                Log.e(TAG, "Shell service unexpected: $readyLine")
                closeQuietly(socket, out, reader)
                return null
            }

            // 发送 create_vd
            out.println(JSONObject()
                .put("cmd", "create_vd")
                .put("id", packageName)
                .put("w", DISPLAY_WIDTH)
                .put("h", DISPLAY_HEIGHT)
                .put("d", DISPLAY_DENSITY)
                .toString())

            // 等待 vd_created
            val respLine = reader.readLine() ?: run {
                Log.e(TAG, "Shell service no VD response")
                closeQuietly(socket, out, reader)
                return null
            }
            val resp = runCatching { JSONObject(respLine) }.getOrNull()
            if (resp?.optString("event") == "vd_created") {
                val displayId = resp.optInt("displayId", -1)
                if (displayId >= 0) {
                    val conn = WindowConn(
                        displayId = displayId,
                        backend = Backend.SOCKET,
                        socket = socket,
                        out = out,
                        reader = reader
                    )
                    windows[packageName] = conn
                    return conn
                }
            }
            Log.e(TAG, "Shell service VD creation failed: $respLine")
            closeQuietly(socket, out, reader)
            null
        } catch (e: Exception) {
            Log.e(TAG, "connectToShellService failed", e)
            closeQuietly(socket)
            null
        }
    }

    /** 把 Surface 通过 Parcel 传给 shell 服务 */
    private fun sendSurfaceToService(conn: WindowConn, packageName: String, surface: Surface) {
        try {
            val parcel = Parcel.obtain()
            parcel.setDataPosition(0)
            surface.writeToParcel(parcel, 0)
            val bytes = parcel.marshall()
            parcel.recycle()

            // 先发 JSON 命令，再发 4 字节长度头 + parcel 数据
            val writer = conn.out ?: throw IllegalStateException("socket connection missing")
            writer.println(JSONObject()
                .put("cmd", "set_surface")
                .put("id", packageName)
                .put("size", bytes.size)
                .toString())

            val lenBuf = byteArrayOf(
                (bytes.size and 0xFF).toByte(),
                ((bytes.size shr 8) and 0xFF).toByte(),
                ((bytes.size shr 16) and 0xFF).toByte(),
                ((bytes.size shr 24) and 0xFF).toByte()
            )
            val os = conn.socket?.outputStream
                ?: throw IllegalStateException("socket connection missing")
            os.write(lenBuf)
            os.write(bytes)
            os.flush()
            Log.d(TAG, "Surface parcel sent (${bytes.size} bytes)")
        } catch (e: Exception) {
            Log.e(TAG, "sendSurfaceToService failed", e)
        }
    }

    // ====================================================================
    // Direct Fallback 路径
    // ====================================================================

    private fun tryDirectLaunch(packageName: String, surface: Surface): Boolean {
        // 普通应用无 CREATE_VIRTUAL_DISPLAY：只能建 untrusted display（创建本身放行，
        // 但第三方 Activity 启动通常会被 AMS 拒绝，仅旧 Android/root 设备可行）。
        val vd = VirtualDisplayFactory.create(
            context,
            "LauncherDirect_$packageName",
            DISPLAY_WIDTH, DISPLAY_HEIGHT, DISPLAY_DENSITY,
            surface,
            trusted = false
        ) ?: return false

        val displayId = vd.display?.displayId ?: -1
        if (displayId < 0) { vd.release(); return false }

        windows[packageName] = WindowConn(
            displayId = displayId,
            backend = Backend.DIRECT,
            directVD = vd
        )

        val ok = launchAppOnDisplay(packageName, displayId)
        if (!ok) {
            vd.release()
            windows.remove(packageName)
        } else {
            displayIds[packageName] = displayId
        }
        return ok
    }

    // ====================================================================
    // 通用操作
    // ====================================================================

    private fun launchAppOnDisplay(packageName: String, displayId: Int): Boolean {
        return try {
            val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            intent.putExtra("pico.vr.position", "near")
            val options = ActivityOptions.makeBasic()
            options.setLaunchDisplayId(displayId)
            context.startActivity(intent, options.toBundle())
            Log.d(TAG, "App launched on displayId=$displayId")
            true
        } catch (e: Exception) {
            Log.e(TAG, "launchAppOnDisplay 失败", e)
            false
        }
    }

    fun updateSurface(packageName: String, surface: Surface) {
        val conn = windows[packageName] ?: return
        when (conn.backend) {
            Backend.DIRECT ->
                try { conn.directVD?.surface = surface } catch (_: Exception) {}

            Backend.AIDL -> ioExecutor.execute {
                    try { conn.aidl?.setSurface(packageName, surface) } catch (e: Exception) {
                        Log.e(TAG, "aidl setSurface failed", e)
                    }
                }

            Backend.SPATIAL ->
                // 捕获会话绑定首块 surface；TextureView 重建等同于重新开窗口，
                // 由 removeDisplay + 重新 launch 处理，这里不做热切换。
                Log.w(TAG, "updateSurface unsupported for SPATIAL backend")

            Backend.SOCKET ->
                ioExecutor.execute { sendSurfaceToService(conn, packageName, surface) }
        }
    }

    fun removeDisplay(packageName: String) {
        val conn = windows.remove(packageName) ?: run {
            displayIds.remove(packageName)
            return
        }
        displayIds.remove(packageName)
        ioExecutor.execute { releaseConn(packageName, conn) }
    }

    private fun closeWindow(packageName: String) {
        val conn = windows.remove(packageName) ?: return
        displayIds.remove(packageName)
        releaseConn(packageName, conn)
    }

    /** 按通道释放虚拟屏与连接资源 */
    private fun releaseConn(packageName: String, conn: WindowConn) {
        when (conn.backend) {
            Backend.SPATIAL ->
                // displayId 字段在此通道复用为 windowContainerId
                try { conn.aidl?.stopSpatialCapture(conn.displayId) } catch (_: Exception) {}

            Backend.AIDL ->
                try { conn.aidl?.releaseVirtualDisplay(packageName) } catch (_: Exception) {}

            Backend.SOCKET -> {
                try {
                    conn.out?.println(
                        JSONObject().put("cmd", "release_vd").put("id", packageName).toString()
                    )
                } catch (_: Exception) {}
                closeQuietly(conn.socket, conn.out, conn.reader)
            }

            Backend.DIRECT ->
                try { conn.directVD?.release() } catch (_: Exception) {}
        }
    }

    private fun closeQuietly(
        socket: LocalSocket? = null,
        out: PrintWriter? = null,
        reader: BufferedReader? = null
    ) {
        try { out?.close() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
    }

    fun cleanup() {
        val keys = windows.keys.toList()
        keys.forEach { removeDisplay(it) }
        Log.d(TAG, "cleanup all")
    }

    fun isRunning(packageName: String? = null): Boolean =
        if (packageName == null) windows.isNotEmpty() else windows.containsKey(packageName)

    fun getDisplayId(packageName: String): Int = displayIds[packageName] ?: -1

    fun sendKeyCode(packageName: String, keyCode: Int) {
        val conn = windows[packageName] ?: return
        ioExecutor.execute {
            try {
                if (conn.backend == Backend.SPATIAL) {
                    // 与触摸同路径：服务进程内 InputManager.injectInputEvent，
                    // 注入前由服务 setFocusSpatialContainer 聚焦目标容器。
                    val ok = conn.aidl?.injectSpatialKey(conn.displayId, keyCode) ?: false
                    Log.d(TAG, "sendKeyCode spatial key=$keyCode ok=$ok")
                    return@execute
                }
                // VD 通道需指定 --display
                val cmd = arrayOf("sh", "-c", "input keyevent --display ${conn.displayId} $keyCode")
                val proc = Runtime.getRuntime().exec(cmd)
                val exit = proc.waitFor()
                Log.d(TAG, "sendKeyCode backend=${conn.backend} key=$keyCode exit=$exit")
            } catch (e: Exception) {
                Log.e(TAG, "sendKeyCode failed", e)
            }
        }
    }

    /**
     * 转发面板触摸到嵌入窗口（仅 SPATIAL 通道）。
     * @param action    MotionEvent.ACTION_DOWN/MOVE/UP/CANCEL
     * @param windowX/Y 已换算到窗口内容坐标系（[CAPTURE_WIDTH]×[CAPTURE_HEIGHT]）
     */
    fun forwardTouch(packageName: String, action: Int, windowX: Float, windowY: Float) {
        val conn = windows[packageName] ?: return
        if (conn.backend != Backend.SPATIAL) return
        ioExecutor.execute {
            try {
                conn.aidl?.injectSpatialTouch(conn.displayId, action, windowX, windowY)
            } catch (e: Exception) {
                Log.w(TAG, "forwardTouch failed action=$action", e)
            }
        }
    }

    /** debug：调整空间容器尺寸，验证隐藏/缩放行为 */
    fun resizeSpatial(packageName: String, w: Int, h: Int, d: Int) {
        val conn = windows[packageName] ?: return
        ioExecutor.execute {
            try {
                conn.aidl?.resizeSpatialContainer(conn.displayId, w, h, d)
            } catch (e: Exception) {
                Log.w(TAG, "resizeSpatial failed", e)
            }
        }
    }

    /** debug：设置嵌入应用真窗可见性（visibility 隐藏导致捕获冻结时可手动恢复） */
    fun setContainerVisible(packageName: String, visible: Boolean) {
        val conn = windows[packageName] ?: return
        ioExecutor.execute {
            try {
                conn.aidl?.setContainerVisibility(conn.displayId, visible)
            } catch (e: Exception) {
                Log.w(TAG, "setContainerVisible failed", e)
            }
        }
    }

    fun killEmbeddedApp(packageName: String) {
        // 关闭启动台内窗口：优先 newProcess 强停（前台任务也能结束），失败退回本地 kill
        ioExecutor.execute {
            if (!forceStopViaNewProcess(packageName)) {
                killBackground(packageName, delayedRetry = true)
            }
        }
    }

    /**
     * 任务中心关闭：优先走 newProcess 的 `am force-stop`——binder 直调、毫秒级返回，
     * **完全不触碰在本机会卡死/超时的 UserService 绑定**（Shizuku v13.6.0 已知缺陷）。
     * shell uid 有权结束任意普通应用的前台任务。失败退回本地 killBackgroundProcesses
     * （立即 + 3s 补杀）。
     */
    fun killAppLocally(packageName: String) {
        ioExecutor.execute {
            if (!forceStopViaNewProcess(packageName)) {
                killBackground(packageName, delayedRetry = true)
            }
        }
    }

    /**
     * 借 Shizuku server 的 newProcess（本机已验证可用的通道，之前能拉起 uid=2000 的
     * 进程）以 shell 身份执行 `am force-stop`。只做状态前置检查 + binder 直调，
     * 绝不调用 bindUserService。
     */
    private fun forceStopViaNewProcess(packageName: String): Boolean {
        return try {
            if (!ShizukuHelper.isRunning() || !ShizukuHelper.isAvailable()) return false
            val binder = Shizuku.getBinder() ?: return false
            val svc = IShizukuService.Stub.asInterface(binder) ?: return false
            val proc = svc.newProcess(arrayOf("am", "force-stop", packageName), null, null)
            val exit = proc.waitFor()
            runCatching { proc.destroy() }
            Log.i(TAG, "am force-stop $packageName via newProcess exit=$exit")
            exit == 0
        } catch (e: Throwable) {
            Log.w(TAG, "force-stop via newProcess failed: $packageName", e)
            false
        }
    }

    private fun killBackground(packageName: String, delayedRetry: Boolean) {
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE)
                as android.app.ActivityManager
            am.killBackgroundProcesses(packageName)
        } catch (_: Exception) {}
        if (delayedRetry) {
            try { Thread.sleep(3_000) } catch (_: InterruptedException) { return }
            try {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE)
                    as android.app.ActivityManager
                am.killBackgroundProcesses(packageName)
            } catch (_: Exception) {}
        }
    }

    // ====================================================================
    // 测试与 ADB 指引
    // ====================================================================

    /** Shizuku 是否可用 */
    fun isShizukuAvailable(): Boolean = ShizukuHelper.isAvailable()

    /** Shizuku 是否在运行（不一定有权限） */
    fun isShizukuRunning(): Boolean = ShizukuHelper.isRunning()

    /** 请求 Shizuku 权限 */
    fun requestShizukuPermission() = ShizukuHelper.requestPermission()

    /**
     * 诊断特权通道（异步）：
     *  1. 先 ping ADB shell helper（LocalSocket）；
     *  2. 再绑定并 ping Shizuku UserService（binder），返回远程 uid；
     * 成功时提示走的是哪条通道。
     */
    fun testShellHelper(onResult: (Boolean) -> Unit = {}) {
        Log.i(TAG, "testShellHelper")
        ioExecutor.execute {
            // 通道 1：ADB socket
            val socketOk = !socketBlockedBySELinux && pingShellService()

            // 通道 2：Shizuku UserService（binder）
            var aidlUid = -1
            val aidlPingOk = if (!socketOk && isShizukuAvailable()) {
                // 测试按钮显式重试：忽略失败冷却（用户可能刚重启/升级了 Shizuku）
                ShizukuHelper.getService(context, forceRetry = true)?.let { svc ->
                    runCatching {
                        if (svc.ping()) {
                            aidlUid = svc.uid
                            true
                        } else false
                    }.getOrDefault(false)
                } == true
            } else false

            val ok = socketOk || aidlPingOk
            val msg = when {
                socketOk -> "ADB Shell 服务连接成功！"
                aidlPingOk && (aidlUid == 2000 || aidlUid == 0) ->
                    "Shizuku 特权服务已就绪（uid=$aidlUid），虚拟屏可正常创建！"
                aidlPingOk ->
                    "Shizuku 服务已连接但 uid=$aidlUid 非 shell/root，虚拟屏可能失败"
                socketBlockedBySELinux && !isShizukuRunning() ->
                    "Shizuku 未运行：请先启动 Shizuku 并授权（本机 SELinux 已拦截 ADB socket 通道）"
                isShizukuRunning() && !isShizukuAvailable() ->
                    "Shizuku 运行中但未授权：请在设置中点击「请求 Shizuku 权限」"
                isShizukuAvailable() ->
                    "Shizuku 已授权但特权服务启动失败" +
                        "(v${ShizukuHelper.serverVersion()},uid=${ShizukuHelper.serverUid()})，" +
                        "崩溃原因见日志 remote| 行，或改用 ADB 命令"
                else -> "特权服务不可用：请启动并授权 Shizuku，或执行 ADB 命令"
            }
            Log.i(TAG, "testShellHelper ok=$ok, socketOk=$socketOk, aidlPingOk=$aidlPingOk, uid=$aidlUid")
            mainHandler.post {
                Toast.makeText(context, msg, if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                onResult(ok)
            }
        }
    }

    /** 单次 ping：连接 abstract socket → 等 ready → ping → 等 pong */
    private fun pingShellService(): Boolean {
        var socket: LocalSocket? = null
        var out: PrintWriter? = null
        var reader: BufferedReader? = null
        return try {
            socket = LocalSocket()
            socket.connect(LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
            out = PrintWriter(socket.outputStream, true)
            reader = BufferedReader(InputStreamReader(socket.inputStream))

            // 等 ready
            reader.readLine()
            // ping
            out.println(JSONObject().put("cmd", "ping").toString())
            val resp = reader.readLine()
            runCatching { JSONObject(resp).optString("event") == "pong" }.getOrDefault(false)
        } catch (e: Exception) {
            if (e.message?.contains("Permission denied", ignoreCase = true) == true) {
                socketBlockedBySELinux = true
            }
            Log.w(TAG, "pingShellService: ${e.message}")
            false
        } finally {
            closeQuietly(socket, out, reader)
        }
    }

    /** 获取 sourceDir，用于拼接 ADB 命令 */
    fun getSourceDir(): String = try {
        packageManager.getApplicationInfo(context.packageName, 0).sourceDir
    } catch (_: Exception) { "" }

    /** 生成完整的 ADB 启动命令（用户在电脑上执行一次即可） */
    fun getAdbStartCommand(): String {
        val sourceDir = getSourceDir()
        return "adb shell \"nohup /system/bin/app_process " +
            "-Djava.class.path=$sourceDir " +
            "/system/bin --nice-name=launcher_shell " +
            "npc.bug.launcher.manager.ShellVDHelper >/dev/null 2>&1 &\""
    }

    fun getAdbInstructions(): String = getAdbStartCommand()

    fun bootstrap() {}

    fun tryGrantPermissions() {
        val pkg = context.packageName
        ioExecutor.execute {
            try {
                Runtime.getRuntime()
                    .exec(arrayOf("sh", "-c", "appops set $pkg PROJECT_MEDIA allow"))
                    .waitFor()
            } catch (_: Exception) {}
        }
    }
}
