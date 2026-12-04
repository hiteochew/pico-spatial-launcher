// IVirtualDisplayService.aidl
package npc.bug.launcher.manager;

import android.view.Surface;
import npc.bug.launcher.manager.ISpatialCaptureListener;

/**
 * 以 shell(2000)/root(0) uid 运行的虚拟屏特权服务（Shizuku UserService）。
 *
 * 通过 binder 通信：PICO OS 6 / Android 14+ 的 SELinux 策略禁止 untrusted_app
 * 连接 shell 域的 unix domain socket（avc denied connectto），但 binder 调用
 * app -> shell 是放行的（Shizuku 自身通道即如此），Surface 作为 Parcelable
 * 可由 binder 原生跨进程序列化（含内部 IGraphicBufferProducer 句柄）。
 */
interface IVirtualDisplayService {
    /** 连通性检测 */
    boolean ping();

    /** 服务进程 uid（预期 2000=shell 或 0=root），用于诊断 */
    int getUid();

    /**
     * 创建虚拟屏并立即绑定 Surface。
     * @return 成功返回 displayId(>=0)；失败返回 -1
     */
    int createVirtualDisplay(String id, in Surface surface, int width, int height, int density);

    /** 更换已有虚拟屏的 Surface（TextureView 重建/尺寸变化时使用） */
    void setSurface(String id, in Surface surface);

    /** 释放指定虚拟屏 */
    void releaseVirtualDisplay(String id);

    /**
     * 以 shell 权限执行 am force-stop 强杀应用任务（普通 App 的
     * killBackgroundProcesses 对前台任务无效）。
     * @return am 命令退出码为 0 视为成功
     */
    boolean forceStopPackage(String packageName);

    /**
     * 在指定虚拟屏上启动应用。必须由本服务（shell uid）发起 startActivity：
     * 普通 App 无权在非 owner 的 trusted 显示器上启动第三方 Activity
     * （SecurityException: Permission Denial ... with launchDisplayId=N）。
     */
    boolean launchApp(String packageName, int displayId);

    /**
     * 空间截屏通道（PICO OS 6 新路线）阶段 1/3：
     * 正常启动应用（不指定 display，系统为其创建 windowContainer），
     * 轮询等待容器进入可见状态。
     *
     * @return 成功返回 windowContainerId(>=0)；失败返回 -1
     */
    int openSpatialContainer(String packageName);

    /**
     * 空间截屏通道 阶段 2/3：读取容器真实几何。
     * 从 SpatialContainerInfo.taskInfo.configuration.windowConfiguration.bounds
     * 取窗口像素 bounds 与 density。启动台据此设置捕获缓冲尺寸与显示矩阵。
     *
     * @return JSON {"left":I,"top":I,"width":I,"height":I,"density":I}；失败返回 null
     */
    String getContainerGeometry(int containerId);

    /**
     * 空间截屏通道 阶段 3/3：对已就绪的容器发起持续捕获（SCREENRECORD 模式），
     * 画面写入 [surface]。之后按需隐藏真窗，并把输入焦点归还启动台，
     * 避免打开嵌入应用把启动台顶到后台。
     *
     * @param hideRealWindow 捕获建立后是否隐藏真实浮动窗口
     *        （先试 setSpatialContainerVisibility(false)，失败回退 SurfaceControl alpha=0）
     * @return 服务端受理返回 true
     */
    boolean attachSpatialCapture(String packageName, int containerId, in Surface surface, boolean hideRealWindow);

    /** 停止空间截屏并恢复窗口可见性 */
    void stopSpatialCapture(int containerId);

    /** 调试：设置容器可见性（真窗隐藏/恢复） */
    boolean setContainerVisibility(int containerId, boolean visible);

    /**
     * 向空间窗口注入单指触摸事件（displayId=0，SOURCE_TOUCHSCREEN）。
     * 实测 PICO 空间 2D 窗口的输入经默认显示器派发，与 `adb shell input tap`
     * 同路径；按下前会先 setFocusSpatialContainer 保证焦点正确。
     *
     * @param action MotionEvent.ACTION_DOWN/MOVE/UP/CANCEL
     * @param x,y    目标窗口坐标系下的像素坐标（窗口逻辑像素，如 1080x1920）
     */
    boolean injectSpatialTouch(int containerId, int action, float x, float y);

    /** 向空间窗口注入按键（DOWN+UP），注入前先聚焦容器 */
    boolean injectSpatialKey(int containerId, int keyCode);

    /** 调试/实验：resizeSpatialContainer(id,[w,h,d])，验证缩放对捕获流的影响 */
    boolean resizeSpatialContainer(int containerId, int w, int h, int d);

    /**
     * 注册捕获会话事件监听（启动台在捕获建立后注册）。
     * 容器被销毁/捕获异常结束时，服务经此回调通知启动台清理。
     */
    void setSpatialCaptureListener(ISpatialCaptureListener listener);

    /**
     * 接口协议版本（握手用）。
     * AIDL 方法变更必须只追加到末尾（code 稳定），并同步 bump 此版本号。
     * 客户端拿到与本地期望不一致的值 = 服务端跑的是旧代码（Shizuku 复用旧
     * :vd 进程），此时新旧接口方法序号错位、调用在参数反序列化阶段静默
     * 失败（proxy 读空 parcel 返回默认值，无异常可捕）——必须卸载重装或
     * 重启 Shizuku 让服务进程加载新 dex。
     */
    int protocolVersion();
}
