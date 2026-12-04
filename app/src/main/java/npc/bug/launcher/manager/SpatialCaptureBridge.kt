package npc.bug.launcher.manager

import android.os.IBinder
import android.util.Log
import android.view.Surface
import androidx.annotation.Keep

/**
 * PICO OS 6 空间容器 / 空间截屏系统服务反射桥。
 *
 * 两个系统服务（servicemanager 注册，实现在 SpatialRuntimeService 原生层）：
 *  - spatial_container → com.spatial.app.ISpatialContainerManager
 *      管理所有空间窗口容器（windowContainer）：列表、可见性、尺寸、焦点……
 *  - screen_capture_service → com.spatial.app.ISpatialScreenCaptureInterface
 *      把指定 windowContainer 的画面持续合成进调用方提供的 Surface。
 *
 * 实测 shell(uid 2000) 可直接 transact（`service call spatial_container 18`
 * 成功返回完整容器列表）；untrusted_app 在 SELinux 层连服务都查不到，
 * 因此本类只在 [ShizukuVDService]（Shizuku :vd 进程，uid 2000）中使用。
 *
 * com.spatial.app.* 是 framework.jar 里的 hidden/test-api 类，本进程加载的是
 * debuggable 的启动台 APK（hidden API 豁免），反射可直接访问。
 *
 * 关键参数键（见 com.spatial.app.SpatialScreenCapture 的 KEY_* 常量）：
 *  - captureType: 1=单帧截屏 2=SCREENRECORD 持续流（嵌入窗口用 2；
 *    3=SCREENCAST 属 FOV/MediaProjection 路径，窗口组路径回 -1002）
 *  - windowContainerId: 捕获目标（SpatialContainerInfo.containerId）
 *  - callingPid: 调用方 pid
 */
@Keep
object SpatialCaptureBridge {

    private const val TAG = "SpatialCaptureBridge"

    private const val SVC_CONTAINER = "spatial_container"
    private const val SVC_CAPTURE = "screen_capture_service"

    private const val CLASS_CONTAINER_STUB = "com.spatial.app.ISpatialContainerManager\$Stub"
    private const val CLASS_CAPTURE_STUB = "com.spatial.app.ISpatialScreenCaptureInterface\$Stub"
    private const val CLASS_CAPTURE_CALLBACK = "com.spatial.app.ISpatialCaptureScreenCallback"
    private const val CALLBACK_DESCRIPTOR = "com.spatial.app.ISpatialCaptureScreenCallback"

    private val containerMgr: Any? by lazy { getService(SVC_CONTAINER, CLASS_CONTAINER_STUB) }
    private val captureSvc: Any? by lazy { getService(SVC_CAPTURE, CLASS_CAPTURE_STUB) }

    /** 当前捕获会话的回调（stopCapture 也要回传同一回调） */
    @Volatile
    private var activeCallback: Any? = null

    /**
     * 构造 ISpatialCaptureScreenCallback：
     * 服务端会反向 binder 回调 onFirstFrameRendered(1) / onCaptureFinished(2) /
     * onCaptureResult(int)(3)，且明确拒绝 null 回调（"runtimeCallback:null → result is NULL"）。
     *
     * 用 Binder + 动态代理实现：代理实现 AIDL 接口，asBinder() 返回自定义 Binder，
     * Binder.onTransact 把三个回调打出日志（首帧到达即证明像素通路打通）。
     * onCaptureFinished（容器销毁/应用崩溃/被顶替）经 [onFinished] 通知调用方清理。
     */
    private fun createCallback(
        containerId: Int,
        onFinished: (Int) -> Unit
    ): Any? {
        return try {
            val cbClass = Class.forName(CLASS_CAPTURE_CALLBACK)
            val callbackBinder = object : android.os.Binder(CALLBACK_DESCRIPTOR) {
                override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                    data.enforceInterface(CALLBACK_DESCRIPTOR)
                    when (code) {
                        1 -> Log.i(TAG, "onFirstFrameRendered <<< 像素通路已通")
                        2 -> {
                            Log.i(TAG, "onCaptureFinished")
                            onFinished(containerId)
                        }
                        3 -> {
                            val code = data.readInt()
                            Log.i(TAG, "onCaptureResult code=$code container=$containerId")
                            // 负码即会话终止（如 -1005 container not found：应用被强杀/
                            // 容器销毁）。注意新会话建立时旧回调也会收到 -2001，
                            // 调用方需按 containerId 是否仍活跃来过滤。
                            if (code < 0) onFinished(containerId)
                        }
                        else -> Log.i(TAG, "callback transact code=$code")
                    }
                    return true
                }
            }
            java.lang.reflect.Proxy.newProxyInstance(
                cbClass.classLoader, arrayOf(cbClass)
            ) { _, method, args ->
                when (method.name) {
                    "asBinder" -> callbackBinder
                    "onCaptureResult" -> Log.i(TAG, "proxy onCaptureResult ${args?.getOrNull(0)}")
                    "onCaptureFinished" -> {
                        Log.i(TAG, "proxy onCaptureFinished")
                        onFinished(containerId)
                    }
                    "onFirstFrameRendered" -> Log.i(TAG, "proxy onFirstFrameRendered")
                    "toString" -> "LauncherSpatialCaptureCallback"
                    "hashCode" -> System.identityHashCode(callbackBinder)
                    "equals" -> args?.getOrNull(0) != null
                    else -> null
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "createCallback failed", e)
            null
        }
    }

    private fun getService(name: String, stubClass: String): Any? = try {
        val sm = Class.forName("android.os.ServiceManager")
        val binder = sm.getMethod("getService", String::class.java).invoke(null, name) as? IBinder
        if (binder == null) {
            Log.e(TAG, "service not found: $name")
            null
        } else {
            Class.forName(stubClass)
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)
        }
    } catch (e: Throwable) {
        Log.e(TAG, "getService($name) failed", e)
        null
    }

    data class ContainerInfo(
        val id: Int,
        val packageName: String?,
        val state: Int,
        val visible: Boolean,
        val isSystem: Boolean,
        val anchor: String? = null
    )

    private fun readAnchor(item: Any, cls: Class<*>): String? = try {
        val ap = cls.getField("anchorParams").get(item) ?: return null
        val ac = ap.javaClass
        fun v(n: String) = ac.getField(n).get(ap)
        "target=${v("anchorTarget")} follow=${v("followType")} " +
            "off=(${v("offsetX")},${v("offsetY")},${v("offsetZ")}) " +
            "rot=(${v("rotationX")},${v("rotationY")},${v("rotationZ")})"
    } catch (e: Throwable) {
        null
    }

    /**
     * 调 ISpatialContainerManager.getRunningContainerList(resolveApp)。
     * 返回系统中全部 windowContainer 的快照。
     */
    @Suppress("UNCHECKED_CAST")
    fun listContainers(resolveApp: Boolean = true): List<ContainerInfo> {
        val mgr = containerMgr ?: return emptyList()
        return try {
            val m = mgr.javaClass.getMethod("getRunningContainerList", Boolean::class.javaPrimitiveType)
            val list = m.invoke(mgr, resolveApp) as? List<Any> ?: return emptyList()
            list.mapNotNull { item ->
                try {
                    val cls = item.javaClass
                    fun field(name: String): Any? =
                        cls.getField(name).get(item)
                    ContainerInfo(
                        id = field("containerId") as? Int ?: return@mapNotNull null,
                        packageName = field("packageName") as? String,
                        state = field("lifeCycleState") as? Int ?: 0,
                        visible = field("isVisible") as? Boolean ?: false,
                        isSystem = field("isSystem") as? Boolean ?: false,
                        anchor = readAnchor(item, cls)
                    )
                } catch (e: Throwable) {
                    Log.w(TAG, "parse container item failed: ${item.javaClass.name}", e)
                    null
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "listContainers failed", e)
            emptyList()
        }
    }

    /**
     * 轮询等待目标包名的 windowContainer 出现并进入前台。
     * 普通 am start 后系统异步创建容器，冷启动可能需数秒。
     * @return containerId；超时返回 -1
     */
    fun waitForContainer(packageName: String, timeoutMs: Long = 10_000L): Int {
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastLog = 0L
        var fallback: ContainerInfo? = null
        while (System.currentTimeMillis() < deadline) {
            val all = listContainers(true)
            val mine = all.filter { it.packageName == packageName }
            // 必须 visible：SRS 的 window group 实体随可见内容创建，
            // 过早捕获会 syncWithContainer 失败（onCaptureResult 负码）。
            val ready = mine.firstOrNull { it.visible }
            if (ready != null) {
                Log.i(
                    TAG,
                    "container ready id=${ready.id} state=${ready.state} " +
                        "visible=${ready.visible} anchor=[${ready.anchor}] (of ${all.size} containers)"
                )
                return ready.id
            }
            fallback = mine.maxByOrNull { it.state } ?: fallback
            val now = System.currentTimeMillis()
            if (now - lastLog > 1000) {
                Log.i(TAG, "waiting VISIBLE container for $packageName, mine=$mine")
                lastLog = now
            }
            try { Thread.sleep(300) } catch (_: InterruptedException) { return -1 }
        }
        // 超时仍不可见：回退用已存在的容器试一次（保留诊断机会）
        return if (fallback != null) {
            Log.w(TAG, "waitForContainer visible timeout, fallback id=${fallback.id}")
            fallback.id
        } else {
            Log.e(TAG, "waitForContainer timeout: $packageName")
            -1
        }
    }

    /**
     * 对指定 windowContainer 发起持续投屏，画面写入 [surface]。
     *
     * 等价 com.spatial.app.SpatialScreenCapture.startScreenCapture：
     * 内部补 callingPid 后 transact startCapture(surface, params, pkg, callback)。
     * 结果回调（onCaptureResult/onCaptureFinished）此处传 null：PoC 阶段只看
     * 返回值与实际帧，失败原因靠系统 logcat。
     *
     * @return 服务端受理返回 true
     */
    fun startCapture(
        packageName: String,
        surface: Surface,
        containerId: Int,
        onFinished: (Int) -> Unit = {}
    ): Boolean {
        val svc = captureSvc ?: return false
        return try {
            val params = android.os.Bundle().apply {
                // 窗口组捕获（SRS SPR-SceneCaptureService）只接受：
                //  1=SCREENCAP 单帧；2=SCREENRECORD 持续流（写入 Surface）。
                // 3=SCREENCAST 是 FOV/MediaProjection 路径的值，窗口组路径
                // 直接回 onCaptureResult(-1002) "invalid captureType:3"。
                putInt("captureType", 2)
                putInt("windowContainerId", containerId)
                putInt("callingPid", android.os.Process.myPid())
                putBoolean("needWatermarker", false)
            }
            // 服务端强制要求非空回调（null 直接 "result is NULL" 拒绝）。
            // 每次都新建：上一路若异常结束（-1005）不会经过 stopCapture，
            // 复用旧回调会带着旧 containerId 的闭包，错配新会话。
            val cb = createCallback(containerId, onFinished)?.also { activeCallback = it }
            if (cb == null) {
                Log.e(TAG, "startCapture: cannot create callback")
                return false
            }
            val cbClass = Class.forName(CLASS_CAPTURE_CALLBACK)
            val m = svc.javaClass.getMethod(
                "startCapture",
                Surface::class.java,
                android.os.Bundle::class.java,
                String::class.java,
                cbClass
            )
            val ok = m.invoke(svc, surface, params, packageName, cb) as? Boolean ?: false
            Log.i(TAG, "startCapture container=$containerId pkg=$packageName accepted=$ok")
            if (!ok) activeCallback = null
            ok
        } catch (e: Throwable) {
            Log.e(TAG, "startCapture failed container=$containerId", e)
            false
        }
    }

    /** 停止投屏（回传启动时的同一回调） */
    fun stopCapture() {
        val svc = captureSvc ?: return
        try {
            val cb = activeCallback ?: createCallback(-1) {}
            val cbClass = Class.forName(CLASS_CAPTURE_CALLBACK)
            val m = svc.javaClass.getMethod("stopCapture", cbClass)
            m.invoke(svc, cb)
            Log.i(TAG, "stopCapture sent")
        } catch (e: Throwable) {
            Log.e(TAG, "stopCapture failed", e)
        } finally {
            activeCallback = null
        }
    }

    private const val CLASS_ANCHOR_PARAMS =
        "com.spatial.app.SpatialContainerParams\$AnchorParams"
    private const val CLASS_PARAMS = "com.spatial.app.SpatialContainerParams"
    private const val CLASS_PARAMS_BUILDER =
        "com.spatial.app.SpatialContainerParams\$WindowGroupParamsBuilder"
    /** SpatialContainerParams.CHANGE_ANCHOR_PARAMS */
    private const val CHANGE_ANCHOR_PARAMS = 0x20
    /** AnchorParams.FOLLOW_TYPE_FOLLOW：跟随相机（CAMERA 锚点） */
    private const val FOLLOW_TYPE_FOLLOW = 0
    /** AnchorParams.FOLLOW_TYPE_NO_FOLLOW：锚点钉在世界坐标，不随头动 */
    private const val FOLLOW_TYPE_NO_FOLLOW = 1

    /**
     * 用 updateSpatialContainer(CHANGE_ANCHOR_PARAMS) 给窗口重新打锚点并加偏移（米）。
     *
     * 【本机固件已证伪】调用不报错、捕获不断，但窗口实际不动：AnchorParams 在
     * native 侧是 PicoKeyboardAnchorInfo，只用于 PICO 键盘相对输入框的定位，
     * 不参与窗口 ContainerTransformSolver 摆位（FOLLOW/NO_FOLLOW、世界偏移均无效）。
     * 方法保留作其他固件/版本的探测尝试。
     *
     * @param followType AnchorParams.FOLLOW_TYPE_FOLLOW=0（跟随相机）/ NO_FOLLOW=1（世界锚定）
     */
    fun relocateContainer(
        containerId: Int,
        x: Float,
        y: Float,
        z: Float,
        followType: Int = FOLLOW_TYPE_NO_FOLLOW
    ): Boolean {
        val mgr = containerMgr ?: return false
        return try {
            val anchorCls = Class.forName(CLASS_ANCHOR_PARAMS)
            val anchor = anchorCls.getConstructor().newInstance()
            anchorCls.getField("followType").setInt(anchor, followType)
            // 必须非 null：WorldSpace 的 SWIG setAnchorTarget(null) 直接 NPE 崩溃，
            // 崩的是空间外壳核心进程，连带杀应用、销毁窗口组（捕获回 -1005）。
            // CAMERA(FOLLOW) 语义下 UUID 无意义，给空串即可。
            anchorCls.getField("anchorTarget").set(anchor, "")
            anchorCls.getField("offsetX").setFloat(anchor, x)
            anchorCls.getField("offsetY").setFloat(anchor, y)
            anchorCls.getField("offsetZ").setFloat(anchor, z)

            val builderCls = Class.forName(CLASS_PARAMS_BUILDER)
            val builder = builderCls.getConstructor(String::class.java).newInstance("")
            builderCls.getMethod("setAnchorParams", anchorCls).invoke(builder, anchor)
            val params = builderCls.getMethod("build").invoke(builder)

            val paramsCls = Class.forName(CLASS_PARAMS)
            val m = mgr.javaClass.getMethod(
                "updateSpatialContainer",
                Int::class.javaPrimitiveType, paramsCls, Int::class.javaPrimitiveType
            )
            m.invoke(mgr, containerId, params, CHANGE_ANCHOR_PARAMS)
            Log.i(TAG, "relocate container=$containerId offset=($x,$y,$z)")
            true
        } catch (e: Throwable) {
            Log.e(TAG, "relocateContainer failed container=$containerId", e)
            false
        }
    }

    /**
     * 清除自定义锚点（anchorParams=null + CHANGE_ANCHOR_PARAMS），
     * 让窗口回到系统默认摆放。用于退出嵌入时复位。
     */
    fun resetPlacement(containerId: Int): Boolean {
        val mgr = containerMgr ?: return false
        return try {
            val builderCls = Class.forName(CLASS_PARAMS_BUILDER)
            val builder = builderCls.getConstructor(String::class.java).newInstance("")
            val params = builderCls.getMethod("build").invoke(builder)
            val paramsCls = Class.forName(CLASS_PARAMS)
            val m = mgr.javaClass.getMethod(
                "updateSpatialContainer",
                Int::class.javaPrimitiveType, paramsCls, Int::class.javaPrimitiveType
            )
            m.invoke(mgr, containerId, params, CHANGE_ANCHOR_PARAMS)
            Log.i(TAG, "resetPlacement container=$containerId")
            true
        } catch (e: Throwable) {
            Log.e(TAG, "resetPlacement failed container=$containerId", e)
            false
        }
    }

    /** 调整容器尺寸三元组（日志中的 size(w,h,d)，单位与创建时一致：宽高像素 + 深度） */
    fun resizeContainer(containerId: Int, w: Int, h: Int, d: Int): Boolean {
        val mgr = containerMgr ?: return false
        return try {
            val m = mgr.javaClass.getMethod(
                "resizeSpatialContainer",
                Int::class.javaPrimitiveType,
                IntArray::class.java
            )
            m.invoke(mgr, containerId, intArrayOf(w, h, d))
            Log.i(TAG, "resize container=$containerId size=($w,$h,$d)")
            true
        } catch (e: Throwable) {
            Log.e(TAG, "resizeContainer failed container=$containerId", e)
            false
        }
    }

    /**
     * 从 SpatialContainerInfo.taskInfo（RunningTaskInfo）取 window/app token。
     * 不同 Android 版本字段名可能是 token / appToken / activityToken。
     */
    private fun findWindowToken(containerId: Int): IBinder? {
        val mgr = containerMgr ?: return null
        val raw = try {
            val m = mgr.javaClass.getMethod("getRunningContainerList", Boolean::class.javaPrimitiveType)
            val list = m.invoke(mgr, true) as? List<*> ?: return null
            list.firstOrNull { item ->
                runCatching {
                    item!!.javaClass.getField("containerId").getInt(item) == containerId
                }.getOrDefault(false)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "findWindowToken: list failed", e)
            return null
        } ?: return null
        val taskInfo = runCatching { raw.javaClass.getField("taskInfo").get(raw) }.getOrNull() ?: return null
        for (name in arrayOf("token", "appToken", "activityToken", "mToken")) {
            val t = runCatching { taskInfo.javaClass.getField(name).get(taskInfo) as? IBinder }.getOrNull()
            if (t != null) {
                Log.i(TAG, "findWindowToken: got token via field=$name for container=$containerId")
                return t
            }
        }
        Log.w(TAG, "findWindowToken: no token field in ${taskInfo.javaClass.name}")
        return null
    }

    /** 记录已隐藏（alpha=0）的窗口 SurfaceControl，停止捕获时恢复 alpha=1 */
    private val hiddenSurfaceControls = java.util.concurrent.ConcurrentHashMap<Int, android.view.SurfaceControl>()

    /**
     * 通过 SurfaceControl.setAlpha(0) 把真窗在空间合成器里变透明。
     * 应用内容仍正常渲染（捕获服务读渲染缓冲，不受 alpha 影响），用户视野里看不到真窗。
     *
     * 步骤：聚焦容器 → IWindowManager.getFocusedWindowToken 取窗口 token
     *   → requestSpaceWindowAnimationControl(token) 取 SurfaceControl
     *   → SurfaceControl.Transaction().setAlpha(sc, 0).apply()
     */
    fun hideContainerSurface(containerId: Int): Boolean {
        val mgr = containerMgr ?: return false
        return try {
            setFocus(containerId)
            // 给系统一点时间把焦点切过去
            try { Thread.sleep(120) } catch (_: InterruptedException) {}

            // 拿容器的窗口 token。优先用 SpatialContainerInfo.taskInfo.token
            // （RunningTaskInfo.token = ActivityRecord 的 appToken）；某些 WMS
            // 变体的 mWindowMap 以此为 key，能直接匹配到 WindowState。
            val token = listContainers(true)
                .firstOrNull { it.id == containerId }
                ?.let { findWindowToken(it.id) }
            if (token == null) {
                Log.w(TAG, "hideContainerSurface: cannot resolve window token for container=$containerId")
                return false
            }

            val sc = try {
                mgr.javaClass.getMethod(
                    "requestSpaceWindowAnimationControl", IBinder::class.java
                ).invoke(mgr, token) as? android.view.SurfaceControl
            } catch (e: Throwable) {
                Log.w(TAG, "requestSpaceWindowAnimationControl failed (perm REAL_GET_TASKS?): ${e.message}")
                null
            }
            if (sc == null) {
                Log.w(TAG, "hideContainerSurface: got null SurfaceControl (REAL_GET_TASKS missing?)")
                return false
            }
            val txCls = Class.forName("android.view.SurfaceControl\$Transaction")
            val tx = txCls.getConstructor().newInstance()
            txCls.getMethod("setAlpha", android.view.SurfaceControl::class.java, Float::class.javaPrimitiveType)
                .invoke(tx, sc, 0f)
            txCls.getMethod("apply").invoke(tx)
            hiddenSurfaceControls[containerId] = sc
            Log.i(TAG, "hideContainerSurface: alpha=0 applied for container=$containerId")
            true
        } catch (e: Throwable) {
            Log.e(TAG, "hideContainerSurface failed container=$containerId", e)
            false
        }
    }

    /** 恢复被 [hideContainerSurface] 隐藏的窗口 alpha=1 */
    fun restoreContainerSurface(containerId: Int) {
        val sc = hiddenSurfaceControls.remove(containerId) ?: return
        try {
            val txCls = Class.forName("android.view.SurfaceControl\$Transaction")
            val tx = txCls.getConstructor().newInstance()
            txCls.getMethod("setAlpha", android.view.SurfaceControl::class.java, Float::class.javaPrimitiveType)
                .invoke(tx, sc, 1f)
            txCls.getMethod("apply").invoke(tx)
            Log.i(TAG, "restoreContainerSurface: alpha=1 for container=$containerId")
        } catch (e: Throwable) {
            Log.e(TAG, "restoreContainerSurface failed", e)
        }
    }

    /**
     * 读取容器真实几何（窗口像素 bounds + density）。
     *
     * 来源：SpatialContainerInfo.taskInfo（ActivityManager.RunningTaskInfo）的
     * configuration.windowConfiguration.bounds —— 标准字段，跨 ROM 稳定。
     * density 取 SpatialContainerInfo.density。
     *
     * @return Triple(left, top, Pair(width, height), density) 形式的数组
     *         [left, top, width, height, density]；读取失败返回 null
     */
    fun getContainerGeometry(containerId: Int): IntArray? {
        val mgr = containerMgr ?: return null
        return try {
            val m = mgr.javaClass.getMethod("getRunningContainerList", Boolean::class.javaPrimitiveType)
            val list = m.invoke(mgr, true) as? List<*> ?: return null
            val raw = list.firstOrNull { item ->
                runCatching {
                    item!!.javaClass.getField("containerId").getInt(item) == containerId
                }.getOrDefault(false)
            } ?: return null
            val cls = raw.javaClass

            // density（SpatialContainerInfo 公开字段）
            val density = runCatching { cls.getField("density").getInt(raw) }.getOrDefault(0)

            // taskInfo.configuration.windowConfiguration.bounds
            val taskInfo = runCatching { cls.getField("taskInfo").get(raw) }.getOrNull()
            var left = 0; var top = 0; var w = 0; var h = 0
            if (taskInfo != null) {
                val config = runCatching {
                    taskInfo.javaClass.getField("configuration").get(taskInfo)
                }.getOrNull()
                val bounds = if (config != null) {
                    runCatching {
                        val wc = config.javaClass.getField("windowConfiguration").get(config)
                        wc.javaClass.getMethod("getBounds").invoke(wc) as? android.graphics.Rect
                    }.getOrNull()
                } else null
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    left = bounds.left; top = bounds.top
                    w = bounds.width(); h = bounds.height()
                }
            }
            if (w <= 0 || h <= 0) {
                Log.w(TAG, "getContainerGeometry: no valid bounds for container=$containerId")
                return null
            }
            Log.i(TAG, "getContainerGeometry container=$containerId " +
                "bounds=[$left,$top ${w}x$h] density=$density")
            intArrayOf(left, top, w, h, density)
        } catch (e: Throwable) {
            Log.e(TAG, "getContainerGeometry failed container=$containerId", e)
            null
        }
    }

    /**
     * 把空间输入焦点切到指定容器（ISpatialContainerManager.setFocusSpatialContainer）。
     * 注入触摸/按键前调用：用户在启动台面板上操作时，系统焦点窗口可能还是
     * 启动台本身，不先聚焦会导致事件投错窗口。
     */
    fun setFocus(containerId: Int): Boolean {
        val mgr = containerMgr ?: return false
        return try {
            val m = mgr.javaClass.getMethod(
                "setFocusSpatialContainer",
                Int::class.javaPrimitiveType
            )
            m.invoke(mgr, containerId)
            true
        } catch (e: Throwable) {
            Log.w(TAG, "setFocus failed container=$containerId: ${e.message}")
            false
        }
    }

    /**
     * 设置 windowContainer 可见性（最小化/恢复走同一接口）。
     * @return 调用未抛异常视为受理
     */
    fun setVisibility(containerId: Int, visible: Boolean): Boolean {
        val mgr = containerMgr ?: return false
        return try {
            val m = mgr.javaClass.getMethod(
                "setSpatialContainerVisibility",
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType
            )
            m.invoke(mgr, containerId, visible)
            Log.i(TAG, "setVisibility container=$containerId visible=$visible")
            true
        } catch (e: Throwable) {
            Log.e(TAG, "setVisibility failed container=$containerId", e)
            false
        }
    }

    /** 诊断用：打印当前全部容器 */
    fun dumpContainers(): String =
        listContainers(true).joinToString(separator = "\n") {
            "#${it.id} ${it.packageName} state=${it.state} visible=${it.visible} sys=${it.isSystem} anchor=[${it.anchor}]"
        }
}
