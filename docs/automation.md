# 自动化与自定义动作

遥控映射可以调用单项动作、宏或菜单。按键映射、宏编辑和自定义菜单都位于电视端设置。应用默认关闭本机 ADB 命令和自定义网络请求，可在「设置和备份」启用。本机 ADB 使用 Android Keystore 生成独立密钥并由系统确认。

宏编辑器接受下列结构。可在测试中用固定坐标替换点击目标。

```json
{
  "globals": {"count": "0"},
  "macros": [
    {
      "id": "show-clock",
      "label": "显示时钟",
      "steps": [
        {"kind": "capture", "name": "count", "operation": "CALC", "value": "{count} + 1", "global": true},
        {"kind": "action", "operation": "CLOCK"}
      ]
    }
  ]
}
```

`set` 支持 `name`、`value`、`global`。`wait` 接受毫秒 `ms`。`call` 使用目标宏 `id`。`capture` 接受 `ADB`、`HTTP`、`TCP` 和 `CALC`，可设置 `line`、`regex` 和 `fallback`。`if` 的 `condition` 支持 `left`、`op`、`right` 或 `all`、`any` 条件列表，分支写为 `then` 和 `else`。变量以 `{name}` 引用。`dynamicGlobals` 可配置每次读取时展开的表达式，例如 `{"playerStatus":"{app.package} · {display.refresh}Hz"}`。内置变量包括 `app.package`、`app.previous`、`display.width`、`display.height`、`display.refresh`、`system.android`、`system.model`、`system.volume`、`system.muted`、`cursor.enabled`、`remapping.enabled`、`recording.enabled`、`adb.enabled`、`media.title`、`date` 和 `time`。

可用触发器包括 `app_enter`、`app_exit`、`boot`、`wake`、`sleep`、`headset`、`bluetooth_connected`、`bluetooth_disconnected`、`media`、`schedule` 和部分系统提供的 `hdmi`。`schedule` 当前接受 `HH:mm`。媒体与蓝牙触发器需要对应系统权限。`log` 需要启用本机 ADB 与日志权限，`value` 为日志行所包含的关键词。启用后从首次读取之后的新日志开始匹配。

网页组件 ZIP 根目录需要 `index.html`。网页可监听 `lrc-state` 事件读取 `time`、`foreground` 和 `sdk`。资源从同一个 ZIP 读取，组件内容不会通过 WebView 访问外网。


