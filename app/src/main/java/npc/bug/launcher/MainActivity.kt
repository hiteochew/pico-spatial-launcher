package npc.bug.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity
import dagger.hilt.android.AndroidEntryPoint
import npc.bug.launcher.debug.DebugBridge

/**
 * 继承 PICO SDK 的 stub SpatialLaunchActivity（实际是 FragmentActivity 的子类），
 * 因此 @AndroidEntryPoint 合法。
 * SpatialLaunchActivity 会在 onCreate 中读取 manifest 的 meta-data，
 * 并用 LauncherApp.launch(::mainApp) 注册好的 mainApp lambda 来渲染窗口。
 */
@AndroidEntryPoint
class MainActivity : SpatialLaunchActivity() {

    private var debugReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BuildConfig.DEBUG) registerDebugReceiver()
    }

    override fun onDestroy() {
        debugReceiver?.let { runCatching { unregisterReceiver(it) } }
        debugReceiver = null
        super.onDestroy()
    }

    /** debug 专用：adb 广播直接触发嵌入流程。 */
    private fun registerDebugReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val pkg = intent?.getStringExtra("pkg") ?: return
                when (intent.action) {
                    ACTION_DEBUG_TAP -> DebugBridge.tapRequests.tryEmit(
                        DebugBridge.Tap(pkg, intent.getFloatExtra("x", -1f), intent.getFloatExtra("y", -1f))
                    )
                    ACTION_DEBUG_RESIZE -> DebugBridge.resizeRequests.tryEmit(
                        DebugBridge.Resize(
                            pkg,
                            intent.getIntExtra("w", -1),
                            intent.getIntExtra("h", -1),
                            intent.getIntExtra("d", 1280)
                        )
                    )
                    ACTION_DEBUG_KEY -> DebugBridge.keyRequests.tryEmit(
                        DebugBridge.Key(pkg, intent.getIntExtra("keyCode", 4))
                    )
                    ACTION_DEBUG_SETVIS -> DebugBridge.visibilityRequests.tryEmit(
                        DebugBridge.Visibility(pkg, intent.getBooleanExtra("visible", true))
                    )
                    else -> DebugBridge.embeddedRequests.tryEmit(pkg)
                }
            }
        }
        val filter = IntentFilter(ACTION_DEBUG_EMBED).apply {
            addAction(ACTION_DEBUG_TAP)
            addAction(ACTION_DEBUG_RESIZE)
            addAction(ACTION_DEBUG_KEY)
            addAction(ACTION_DEBUG_SETVIS)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
        debugReceiver = receiver
    }

    private companion object {
        const val ACTION_DEBUG_EMBED = "npc.bug.launcher.DEBUG_EMBED"
        const val ACTION_DEBUG_TAP = "npc.bug.launcher.DEBUG_TAP"
        const val ACTION_DEBUG_RESIZE = "npc.bug.launcher.DEBUG_RESIZE"
        const val ACTION_DEBUG_KEY = "npc.bug.launcher.DEBUG_KEY"
        const val ACTION_DEBUG_SETVIS = "npc.bug.launcher.DEBUG_SETVIS"
    }
}
