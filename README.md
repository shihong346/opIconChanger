# ColorOS 图标工坊

当前发布版本：**v1.2-beta**（包名 `io.github.colorosiconworkshop`）。

一个针对 OnePlus / ColorOS 桌面的 LSPosed 模块，用来为已安装应用替换桌面图标。

## 适配环境

以下信息来自本机环境和用户提供的系统桌面包：

- **手机型号**：OnePlus `PLK110`
- **系统版本**：Android 17（SDK 37）
- **系统桌面**：`com.android.launcher`，版本 **17.6.4**（versionCode `170060004`，compileSdk 37）
- **显示分辨率**：1272×2631，560 dpi
- **模块包名**：`io.github.colorosiconworkshop`
- **适配目标**：ColorOS 桌面图标目录 `/data/oplus/uxicons/choose/<包名>.png`
- **LSPosed 作用域**：`com.android.launcher`
- **Xposed API**：libxposed API 102

> 当前适配和验证目标为上述设备与桌面版本，其他 OnePlus / OPPO 机型和桌面版本尚未验证。

## 功能

- 自动读取手机可启动应用列表，显示应用图标，支持按应用名称或包名搜索
- 选择本地图片后进入内置裁剪页：拖动、双指缩放、滑块缩放
- 输出 512×512 方形图标，由桌面按系统原生规则渲染
- Root 模式：写入 `/data/oplus/uxicons/choose/<包名>.png`，随后自动重启桌面进程
- 无 Root 时回退到 LSPosed Hook，由桌面进程写入图标并触发刷新
- 支持清除已设置的自定义图标

## 安装与权限

1. 安装 APK，并安装/启用支持 **libxposed API 102** 的 LSPosed。
2. 在 LSPosed 中启用 **ColorOS 图标工坊**，作用域勾选 `com.android.launcher`。
3. 给模块授予 Root 权限（Magisk / KernelSU / APatch 弹窗允许）。
4. 重启桌面后打开模块使用。

## 使用

1. 点「选择手机应用」，通过搜索选择目标应用。
2. 点「选择图标图片」，选一张本地图片。
3. 进入裁剪页，拖动、双指或滑块缩放，确认白色圆角框内的区域。
4. 保存后，模块会优先通过 Root 写入图标并重启桌面；Root 不可用时自动回退到 LSPosed Hook。
5. 需要恢复原图标时，选中对应应用并点「清除该应用自定义图标」。

## 命名规则

- 应用包名：`io.github.colorosiconworkshop`
- 采用 GitHub 常用的反向域名形式 `io.github.<项目名>`，全小写、无空格，符合 Android 包名和 GitHub 仓库命名规范
- 项目名：`ColorOS-Icon-Workshop`

## 说明

模块只修改 `/data/oplus/uxicons/choose` 下的自定义图标文件，不修改系统分区或桌面 APK。快捷方式、文件夹预览、主题/深色图标等特殊场景可能仍使用原图标。
