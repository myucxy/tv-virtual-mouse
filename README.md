# TV 虚拟空鼠

用电视遥控器的方向键控制鼠标光标，按确定键点击。应用也支持遥控器按键映射、应用快捷启动和自动化。界面支持方向键导航，最低系统要求为 Android 14（API 34）。

![Android TV 模拟器中的 TV 虚拟空鼠首页](docs/screenshots/remote-mappings.png)

## 功能

| 功能 | 可以做什么 |
| --- | --- |
| 遥控映射 | 为按键配置单击、双击和长按，支持全局规则、指定应用和排除列表 |
| 虚拟鼠标 | 用方向键移动光标，长按方向键加速。用确定键点击或切换滚动模式 |
| 快捷操作 | 打开五向快捷面板、自定义菜单、应用栏和最近应用 |
| 自动化 | 使用 JSON 编排宏，通过按键、定时、前台应用或系统事件触发。支持条件、变量和嵌套宏 |
| 电视工具 | 截图、录屏、媒体面板、夜间遮罩、显示模式、应用锁，以及通过 JSON 导出和恢复配置 |

更多用法见[自动化与自定义动作](docs/automation.md)，设备实测和限制见[兼容性与验证](docs/coverage.md)。

## 安装与上手

1. 从 [GitHub Releases](https://github.com/myucxy/tv-virtual-mouse/releases/latest) 下载 `tv-virtual-mouse.apk`，在电视端打开 APK 安装。也可以使用 `adb install -r tv-virtual-mouse.apk`。
2. 打开 TV 虚拟空鼠，从「试用工具 → 打开无障碍设置」启用「TV 虚拟空鼠 · 输入服务」。返回应用后，右上角会显示服务状态。
3. 进入「遥控映射 → 添加按键」，按一下想映射的遥控器按键，再选择触发方式和动作。例如把菜单键长按设为「切换鼠标」。
4. 在鼠标模式下，方向键移动光标，短按确定键点击。按住确定键 **200 毫秒**后出现进度环，满 **800 毫秒**再松手会切换滚动锁定。锁定时显示蓝色光标和四向角标，按方向键即可滑动。返回键关闭光标。

![模拟器中的滚动锁定光标](docs/screenshots/scroll-mode.png)

### 应用更新

正式版默认每天在打开应用时检查 GitHub Releases。也可在「设置和备份 → 应用更新」手动检查或关闭自动检查。发现新版本后，选择「下载并安装」，再在电视的系统界面确认安装。首次从调试版迁移时，请先导出配置。[发布与更新说明](docs/releases.md)

### 鼠标点击方式

在「设置和备份 → 鼠标点击方式」选择适合电视的模式。

| 模式 | 行为 |
| --- | --- |
| 自动 · 优先无障碍 | 先点击目标应用公开的无障碍控件。需要坐标手势时，已授权本机 ADB 会优先用于定位点击，否则由 Android 无障碍手势执行。 |
| 无障碍 · 不使用 ADB | 优先点击无障碍控件，其余位置尝试系统手势。发送坐标手势需要固件支持模拟触摸。 |
| 本机 ADB | 在「本机 ADB 和网络操作」允许连接、填写端口并完成电视端授权后，通过电视自己的 ADB 执行坐标点击和滑动。 |

厂商专用按键、坐标手势和刷新率切换取决于电视固件。在已测试的小米电视上，系统未声明模拟触摸能力，视频播放器等自绘区域通常需要本机 ADB 点击。

### 开机和唤醒恢复

「设置和备份 → 开机和唤醒恢复」提供彼此独立的输入服务恢复与 ADB 调试恢复开关。对支持这项操作的设备，可以用已授权的 ADB 会话为应用授予写系统设置权限，再打开需要的开关。

```sh
adb shell pm grant io.github.livingroomcontrols android.permission.WRITE_SECURE_SETTINGS
```

需要唤醒时恢复的设备可从同一页面为恢复入口开启通知访问。恢复 ADB 的结果取决于固件和设备原有的调试配置。

## 界面截图

截图来自 Android TV 14 模拟器，使用应用自己的界面。

| 试用工具 | 自动化 | 开机和唤醒恢复 |
| --- | --- | --- |
| ![试用工具](docs/screenshots/tools.png) | ![自动化菜单与宏入口](docs/screenshots/automation.png) | ![开机和唤醒恢复设置](docs/screenshots/startup-recovery.png) |

## 从源码构建

准备 **JDK 17**、**Android SDK Platform 36**、**Build Tools 35.0.0** 和 **Platform-Tools**。可以在 Android Studio 的 SDK Manager 中安装 SDK 组件，然后打开项目根目录，也可以设置 `JAVA_HOME` 和 `ANDROID_HOME` 后使用命令行。仓库附带 Gradle Wrapper，首次构建会下载 Gradle 与依赖。

**Windows PowerShell**

```powershell
.\gradlew.bat assembleDebug lintDebug testDebugUnitTest assembleDebugAndroidTest
```

**macOS / Linux**

```sh
sh ./gradlew assembleDebug lintDebug testDebugUnitTest assembleDebugAndroidTest
```

调试包输出到 `app/build/outputs/apk/debug/app-debug.apk`。应用 ID 为 `io.github.livingroomcontrols`。

### 模拟器测试

在 Android Studio 的 Device Manager 中创建并启动 Android TV 14 模拟器。用 `adb devices` 确认模拟器序列号。Windows 上可以运行下列脚本，它会安装两个 APK 并执行冒烟测试。

```powershell
.\tools\test-emulator.ps1 -Serial emulator-5554
```

其他平台可以用 `adb -s emulator-5554 install -r <apk>` 分别安装调试包和 `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`，然后运行下列命令。使用实际的模拟器序列号替换示例值。

```sh
adb -s emulator-5554 shell am instrument -w -r io.github.livingroomcontrols.test/io.github.livingroomcontrols.AndroidSmokeTest
```

## 工程目录

| 路径 | 内容 |
| --- | --- |
| `app/src/main/` | Android 应用源码、资源和无障碍服务配置 |
| `app/src/test/` | 单元测试与 Robolectric 测试 |
| `app/src/androidTest/` | Android TV 模拟器冒烟测试 |
| `docs/` | 使用说明、兼容性记录和模拟器截图 |
| `tools/` | Windows 构建与模拟器测试脚本 |
| `gradle/wrapper/` | Gradle Wrapper 与固定版本配置 |

## 许可证

项目源码采用 [MIT 许可证](LICENSE)。Gradle Wrapper 文件沿用上游 Apache 2.0 条款，脚本保留上游版权声明，Wrapper JAR 附带许可证。[Gradle Wrapper 文档](https://docs.gradle.org/8.14.3/userguide/gradle_wrapper.html)
