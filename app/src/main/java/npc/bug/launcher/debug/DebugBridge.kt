package npc.bug.launcher.debug

import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * 仅用于调试的跨层事件桥：允许通过 adb 广播触发"启动台内启动"与模拟触摸，
 * 免去在空间 UI 里做长按/手柄操作。release 构建中 MainActivity 不会注册接收器。
 *
 * 用法：
 * adb shell am broadcast -a npc.bug.launcher.DEBUG_EMBED --es pkg npc.bug.cast
 * adb shell am broadcast -a npc.bug.launcher.DEBUG_TAP --es pkg npc.bug.cast \
 *     --ef x 539 --ef y 912
 * （x/y 为窗口内容坐标，1080x1920 空间）
 */
object DebugBridge {
    @JvmField
    val embeddedRequests = MutableSharedFlow<String>(extraBufferCapacity = 4)

    data class Tap(val pkg: String, val x: Float, val y: Float)

    @JvmField
    val tapRequests = MutableSharedFlow<Tap>(extraBufferCapacity = 4)

    data class Resize(val pkg: String, val w: Int, val h: Int, val d: Int)

    @JvmField
    val resizeRequests = MutableSharedFlow<Resize>(extraBufferCapacity = 4)

    data class Key(val pkg: String, val keyCode: Int)

    @JvmField
    val keyRequests = MutableSharedFlow<Key>(extraBufferCapacity = 4)

    data class Visibility(val pkg: String, val visible: Boolean)

    @JvmField
    val visibilityRequests = MutableSharedFlow<Visibility>(extraBufferCapacity = 4)
}
