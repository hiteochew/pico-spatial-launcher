package npc.bug.launcher.manager

import android.hardware.display.VirtualDisplay
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Parcel
import android.os.Process
import android.util.Log
import android.view.Surface
import androidx.annotation.Keep
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.util.concurrent.ConcurrentHashMap

/**
 * Shell 进程 VirtualDisplay 持久服务。
 *
 * 架构（对标 VoyageOS CoreMain）：
 *   CREATE_VIRTUAL_DISPLAY 在 Android 14+ 是 signature 权限，pm grant 无效。
 *   shell uid (2000) 在 AOSP 中被豁免此权限检查。
 *
 *   用户通过 adb shell 执行一次（持久后台运行，nohup 不随 adb 断开退出）：
 *     adb shell "nohup /system/bin/app_process \
 *       -Djava.class.path=/data/app/.../base.apk \
 *       /system/bin --nice-name=launcher_shell \
 *       npc.bug.launcher.manager.ShellVDHelper >/dev/null 2>&1 &"
 *
 *   启动台 App 通过 LocalSocket（abstract namespace "launcher_shell_vd"）
 *   连接到此服务，按需创建/释放 VirtualDisplay、绑定 Surface。
 *
 * 协议（JSON 行 + 可选二进制 Surface parcel）：
 *   Launcher → Helper:
 *     {"cmd":"ping"}                                    保活
 *     {"cmd":"create_vd","id":"pkg","w":1080,"h":720,"d":320}  创建虚拟屏
 *     {"cmd":"set_surface","id":"pkg","size":N}         绑定 Surface（parcel 紧随）
 *     {"cmd":"release_vd","id":"pkg"}                   释放指定虚拟屏
 *     {"cmd":"shutdown"}                                服务退出
 *   Helper → Launcher:
 *     {"event":"ready"}                                 服务就绪
 *     {"event":"vd_created","id":"pkg","displayId":N}   创建成功
 *     {"event":"error","id":"pkg","message":".."}       失败
 *     {"event":"pong"}                                  ping 回包
 */
@Keep
class ShellVDHelper {

    companion object {
        private const val TAG = "ShellVDHelper"
        private const val SOCKET_NAME = "launcher_shell_vd"

        /**
         * app_process 无 Application：先 systemMain 拿 system Context（内部自带
         * Looper.prepare 保护），再派生 com.android.shell 包上下文（与 uid 2000 匹配）。
         */
        private val sysContext: android.content.Context? by lazy {
            val sys = VirtualDisplayFactory.systemContext()
            sys?.let { VirtualDisplayFactory.shellContext(it) } ?: sys
        }

        @JvmStatic
        fun main(args: Array<String>) {
            val uid = Process.myUid()
            Log.i(TAG, "ShellVDHelper starting, uid=$uid, pid=${Process.myPid()}")
            println("ShellVDHelper uid=$uid pid=${Process.myPid()}")

            if (uid != 2000 && uid != 0) {
                Log.w(TAG, "uid=$uid 不是 shell(2000) 或 root(0)，VirtualDisplay 可能失败")
                println("WARNING: uid=$uid, expected 2000(shell) or 0(root)")
            }
            if (sysContext == null) {
                Log.e(TAG, "system Context unavailable, abort")
                return
            }

            try {
                serve()
            } catch (e: Exception) {
                Log.e(TAG, "fatal", e)
                e.printStackTrace()
            }
            Log.i(TAG, "ShellVDHelper exiting")
        }

        // 每个包名对应的 VirtualDisplay
        private val vds = ConcurrentHashMap<String, VirtualDisplay>()

        private fun serve() {
            // 在 shell 进程内创建 LocalServerSocket（abstract namespace），App 端作为 client 连接
            val serverSocket = LocalServerSocket(SOCKET_NAME)
            Log.i(TAG, "Listening on abstract socket: $SOCKET_NAME")

            while (true) {
                val client = try {
                    serverSocket.accept()
                } catch (e: Exception) {
                    Log.e(TAG, "accept failed", e)
                    break
                }

                // 每个连接独立线程处理
                Thread {
                    handleClient(client)
                }.apply { isDaemon = true; name = "VD-Client" }.start()
            }

            try { serverSocket.close() } catch (_: Exception) {}
        }

        private fun handleClient(client: LocalSocket) {
            var out: PrintWriter? = null
            var reader: BufferedReader? = null
            try {
                out = PrintWriter(client.outputStream, true)
                reader = BufferedReader(InputStreamReader(client.inputStream))

                out.println(JSONObject().put("event", "ready").toString())

                while (true) {
                    val line = reader.readLine() ?: break
                    val msg = runCatching { JSONObject(line) }.getOrNull() ?: continue
                    val cmd = msg.optString("cmd")
                    val id = msg.optString("id", "")

                    when (cmd) {
                        "ping" -> {
                            out.println(JSONObject().put("event", "pong").toString())
                        }

                        "create_vd" -> {
                            val w = msg.optInt("w", 1080)
                            val h = msg.optInt("h", 720)
                            val d = msg.optInt("d", 320)
                            val vd = createVirtualDisplay("LauncherVD_$id", w, h, d)
                            if (vd != null) {
                                vds[id] = vd
                                val displayId = vd.display?.displayId ?: -1
                                Log.i(TAG, "VD created for $id, displayId=$displayId")
                                out.println(JSONObject()
                                    .put("event", "vd_created")
                                    .put("id", id)
                                    .put("displayId", displayId)
                                    .toString())
                            } else {
                                out.println(JSONObject()
                                    .put("event", "error")
                                    .put("id", id)
                                    .put("message", "createVirtualDisplay returned null")
                                    .toString())
                            }
                        }

                        "set_surface" -> {
                            val size = msg.optInt("size", 0)
                            if (size > 0) {
                                try {
                                    // 读 4 字节长度头 + parcel 数据
                                    val bytes = ByteArray(size + 4)
                                    val `in` = client.inputStream
                                    var total = 0
                                    while (total < size + 4) {
                                        val n = `in`.read(bytes, total, bytes.size - total)
                                        if (n < 0) break
                                        total += n
                                    }
                                    val parcel = Parcel.obtain()
                                    val actualLen = (total - 4).coerceAtLeast(0)
                                    parcel.unmarshall(bytes, 4, actualLen)
                                    parcel.setDataPosition(0)
                                    val surface = Surface.CREATOR.createFromParcel(parcel)
                                    parcel.recycle()
                                    vds[id]?.surface = surface
                                    Log.i(TAG, "Surface bound to VD $id")
                                } catch (e: Exception) {
                                    Log.e(TAG, "set_surface failed for $id", e)
                                }
                            }
                        }

                        "release_vd" -> {
                            vds.remove(id)?.let { vd ->
                                try { vd.release() } catch (_: Exception) {}
                                Log.i(TAG, "VD released for $id")
                            }
                        }

                        "shutdown" -> {
                            Log.i(TAG, "shutdown received")
                            vds.forEach { (_, vd) -> try { vd.release() } catch (_: Exception) {} }
                            vds.clear()
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "client handler error", e)
            } finally {
                try { out?.close() } catch (_: Exception) {}
                try { reader?.close() } catch (_: Exception) {}
                try { client.close() } catch (_: Exception) {}
            }
        }

        private fun createVirtualDisplay(name: String, width: Int, height: Int, density: Int): VirtualDisplay? =
            VirtualDisplayFactory.create(
                sysContext!!, name, width, height, density, surface = null, trusted = true
            )
    }
}
