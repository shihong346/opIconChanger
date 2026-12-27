# ColorOS 图标工坊

针对 OnePlus / ColorOS 桌面（验证目标 17.6.4，包名 `com.android.launcher`）的 LSPosed 模块，用来为已安装应用替换桌面图标。

## 功能

- 自动读取手机可启动应用列表，显示图标，支持按应用名称或包名搜索
- 选择本地图片后进入内置裁剪页：拖动、双指缩放、滑块缩放
- 输出 512×512 方形图标，由桌面按系统原生规则渲染
- Root 模式：写入 `/data/oplus/uxicons/choose/<包名>.png`，随后自动重启桌面进程
- 无 Root 时回退到 LSPosed Hook，由桌面进程写入图标并触发刷新
- 支持清除已设置的自定义图标

## 安装与权限

1. 安装 APK，并安装/启用支持 libxposed API 102 的 LSPosed。
2. 在 LSPosed 中启用 **ColorOS 图标工坊**，作用域勾选 `com.android.launcher`（部分 OPPO 设备为 `com.oppo.launcher`）。
3. 给模块授予 Root 权限（Magisk / KernelSU / APatch 弹窗允许）。
4. 重启桌面后打开模块使用。

## 包名与命名

- 应用包名：`io.github.colorosiconworkshop`
- 拼写规则：使用 GitHub 常用的反向域名形式 `io.github.<项目名>`，全小写、无空格，符合 Android 包名和 GitHub 仓库命名规范
- 项目名：`ColorOS-Icon-Workshop`

## 说明

模块只修改 `/data/oplus/uxicons/choose` 下的自定义图标文件，不修改系统分区或桌面 APK。快捷方式、文件夹预览、主题/深色图标等特殊场景可能仍使用原图标。
