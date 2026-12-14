# 飞渡图标

沿用原来的手机轮廓和折纸箭头，采用 shadcn Zinc 中性色：深色底 `#18181B`、浅色主体 `#FAFAFA`、灰色折面 `#D4D4D8`。使用纯色背景和简洁线条，与应用的卡片、边框和按钮风格保持一致。图标由项目内的矢量路径生成。

- `icon.svg`：可编辑矢量母版。
- `icon-monochrome.svg`：透明底单色矢量图标。
- `icon-1024.png`：1024 × 1024 透明圆角 PNG。
- `preview.html`：设计说明、圆角/圆形/单色效果及小尺寸预览。
- `../res/`：桌面、圆形、自适应、Android 13 单色、页面顶部和通知图标。

## 重新生成

在项目根目录运行：

```bash
python3 design/generate_icons.py
./build.sh
```

生成脚本使用 Python 标准库及本机已安装的 Cairo 动态库，图形路径集中在脚本顶部。可通过 `CAIRO_LIBRARY` 指定动态库。Android 前景使用 108dp 画布，主体位于中心安全区；常规 PNG 与页面图标按自适应图标中央 72dp 的可见区域导出。通知使用透明底白色图形，并放大以适合 24dp 显示。

图标资源已经生成并保存在 `res` 中，正常构建 APK 无需 Python 或 Cairo。
