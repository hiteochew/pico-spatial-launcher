// ISpatialCaptureListener.aidl
package npc.bug.launcher.manager;

/**
 * 空间捕获会话事件回调（Shizuku 服务 → 启动台）。
 * 目前只用于会话异常/被动结束（容器被系统销毁、应用崩溃等）后，
 * 通知启动台释放连接并移除嵌入卡片。
 */
oneway interface ISpatialCaptureListener {
    /** 捕获会话结束（onCaptureFinished），containerId 已不可用 */
    void onCaptureEnded(int containerId);
}
