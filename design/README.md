# 手机飞连代理图标

采用飞连原图的蓝色渐变（`#008CFF` → `#0041FF`），用白色手机轮廓和向外飞出的折纸箭头表达“手机提供连接，再转发给 Mac”。浅蓝折面保留飞连原图的折纸意象，手机轮廓帮助区分两个应用。

- `icon.svg`：可编辑矢量母版。
- `icon-1024.png`：1024 × 1024 透明圆角 PNG。
- `preview.html`：原图对照、圆角/圆形/单色效果及小尺寸预览。
- `reference/`：从手机已安装飞连 APK 直接提取的原始图标。
- `../res/`：桌面、圆形、自适应、Android 13 单色、页面顶部和通知图标。

## 原图来源

2026-12-11 通过 ADB 从手机提取 `com.volcengine.corplink`，版本 `3.3.28`（versionCode `332800`）。使用 Android SDK 的 `aapt2 dump badging` 确认应用图标引用，使用 Python `zipfile` 原样提取 PNG，无重绘或放大。

| APK 资源 | 导出文件 | 尺寸 |
|---|---|---|
| `res/9w.png` | `reference/feilian-mdpi.png` | 48 × 48 |
| `res/yn.png` | `reference/feilian-hdpi.png` | 72 × 72 |
| `res/FS.png` | `reference/feilian-xhdpi.png` | 96 × 96 |
| `res/RJ.png` | `reference/feilian-xxhdpi.png` | 144 × 144 |
| `res/o-.png` | `reference/feilian-xxxhdpi.png` | 192 × 192 |

最大原图的 SHA-256：`8b62fe725b4fd82e934bfa10d277ebb0a99c2c62e970f2d2a1b187f9a44678dc`。原图保留作设计参考，应用使用新绘制的图标。

## 重新生成

在 `PhoneProxy` 目录运行：

```bash
python3 design/generate_icons.py
./build.sh
```

生成脚本使用 Python 标准库及本机已安装的 Cairo 动态库，图形路径集中在脚本顶部。Android 前景使用 108dp 画布，主体位于中心安全区；常规 PNG 与页面图标按自适应图标中央 72dp 的可见区域导出。通知使用透明底白色图形，并放大以适合 24dp 显示。

图标资源已经生成并保存在 `res` 中，正常构建 APK 无需 Python 或 Cairo。
