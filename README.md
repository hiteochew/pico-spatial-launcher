# PICO 空间启动台

面向 PICO OS 的空间化 Android 启动台：把应用标签页变成摆在房间里的 3D 纸箱，抬手即可取用应用。

![任务中心](docs/screenshots/task-center.png)

## 主要功能

- 传统列表 / 空间双模式
- 自定义分类标签页
- 空间模式
- 应用管理
- 任务中心
- 3D 数字时钟与任务中心纸箱

## 构建与安装

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release 构建：

```bash
./gradlew assembleRelease
```
