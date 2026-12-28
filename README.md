# ColorOS 图标工坊 1.4-beta-theme-fix

包名 `io.github.colorosiconworkshop`，versionCode 14，minSdk 26，targetSdk 35。现代 libxposed API 102，作用域仅 `com.android.launcher`。这是系统桌面图标模块，不需要给支付宝或其他被换图标的应用勾选作用域。

## 验证

1. 用同一测试证书签名的 1.4 覆盖上次的 1.3，不要清空应用或系统桌面数据。在 LSPosed 确认模块与系统桌面作用域已启用，然后重启桌面进程或手机。首次运行后回到桌面一次，让桌面向工坊登记。
2. 保持主题商店的图标包开启，先用普通 1×1 支付宝应用图标测试，不要用“扫一扫”等桌面快捷方式。已保存的图标可以先直接检查；需要重新保存时 Activity 留空。工坊保留了旧版的可选 Root 写入及重启桌面功能；未授权 Root 时由桌面模块读取配置。
3. 返回桌面再打开工坊，选择支付宝。缓存、显示、动态主题处的勾表示成功注册了回调。下方单个应用的回执展示当前这批配置在桌面进程实际走到哪一步。显示图标生成不代表已经在屏幕上看到最终结果。再检查一个未配置应用是否保留主题，并测试清除后恢复。
4. 如桌面异常，可先在 LSPosed 停用模块后重启手机。要撤销已保存的原生图标文件，先在工坊里清除该应用的自定义图标；不建议清理桌面数据。

## 实现与测试

- `IconCallbacks` 使用真实 `XposedInterface.Chain.getArgs(): List<Object>`。按应用组件、包名的顺序匹配；在 `loadIcon` 和 `ItemInfoWithIcon.newIcon` 两处构造新的 BitmapInfo，保留原尺寸、用户、角标和停用状态。只对同一组件刚生成的同一个 Drawable 拒绝 `applyFancyIcon` 接管。单独保留 `getMorphIconDrawable` 大图标路径。
- `IconStore` 在后台读取配置索引，配置版本变化后更新。有配置但模块图片不可读时可回退为 ColorOS 已选的 PNG。配置正常且为空时不再使用残留 PNG。`IconProvider` 限本应用和系统桌面调用。
- 本次手机 Ubuntu 构建使用 JDK 17、Android 35 API、libxposed-api 102（仅编译期）、D8、aapt2（Android 34 平台资源表）、zipalign 和 apksigner。`bash build-local.sh` 提供同样的本地离线编译、JVM 测试和未签名 APK 打包流程，依赖及参数见脚本开头；也保留了原 Gradle 工程。需自行使用自己的 Android 签名证书签名，源码包不含测试私钥。
- `host-tests` 使用真实 libxposed 接口和简化的 Android/桌面替身，在 JVM 上检查 35 项条件（含旧缓存、成功读取既有文件、参数异常、组件别名、回退、主题、清除）。不等价于 LSPosed 实机加载、真实图片解码或视觉测试。
