# Redmi TV Home

为 **Redmi G Pro 32U** 定制的 Android TV 桌面。用遥控器从首页切换电脑输入源、整理常用应用，或打开小米应用商店。基于 [CleanYourTV](https://github.com/Gathin23/cleanyourtv/tree/718f98c96e6823045fd1fd82edd73d70deaf01fa) 独立维护，保留上游历史和 MIT 许可。非小米官方项目。

## 首页

| 入口 | 行为 |
| --- | --- |
| USB-C | 输入 30。收到 HW10 断开事件后隐藏，状态未知时保留 |
| HDMI 1 / HDMI 2 | 分别切到输入 23 / 24 |
| 应用库 | 列出可启动的非系统应用，提供下载和更新入口 |
| 应用图标 | 长按可整理主页或请求卸载普通应用，卸载须经系统确认 |

输入编号、小米播放器和商店入口依赖具体固件。适配依据为 MiTV-MFFU1 的自用版本。公开版使用独立应用 ID `io.github.adamsupertramp.redmitvhome`，未在实机验证默认 Home 资格。部分固件限制第三方桌面，请保留原生桌面和恢复入口。安装公开版无法覆盖其他包名的桌面。

## 从源码构建

使用 JDK 17、Android SDK Platform 34 和 Build Tools 34.0.0。将 ANDROID_HOME 指向 SDK，首次构建需下载 Gradle 和依赖。

```sh
cd launcher
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。默认 release 产物为 `app/build/outputs/apk/release/app-release-unsigned.apk`，必须自行签名后才能安装。构建过程不连接电视。源码版本 **3.2-redmi1** 对应 versionCode 12。

## 维护与发布

- [MainActivity](launcher/app/src/main/java/com/gathin/tvhome/MainActivity.java) 负责输入事件和顶部入口。[AppLibraryDialog](launcher/app/src/main/java/com/gathin/tvhome/AppLibraryDialog.java) 负责应用库。[config.xml](launcher/app/src/main/res/values/config.xml) 定义默认布局。
- 如需自定义入口名称，在仓库根目录的 `.local/res/values/` 下定义字符串 `redmi_usbc`、`redmi_hdmi1`、`redmi_hdmi2`。构建 release 时加 `-PlocalResources=true`。该目录不纳入版本管理。
- 仅为自己拥有的应用设置 `-PlauncherApplicationId`。使用 `-PlocalSigning=true` 时，通过环境变量 `CLEANYOUTV_KEYSTORE`、`CLEANYOUTV_STORE_PASS`、`CLEANYOUTV_KEY_ALIAS`、`CLEANYOUTV_KEY_PASS` 传入签名信息。密钥库使用绝对路径，存放在仓库外。
- 发布新版本时更新 [build.gradle](launcher/app/build.gradle) 中的版本号，运行测试，核对包名、签名证书和权限，再为源码打标签。更新已有安装须保持应用 ID 和签名一致。使用 APK 哈希校验的外部控制器需在实际升级后同步核验新值。
- 真机回归覆盖三个输入、USB-C 插拔、应用库焦点、图标长按及 Home 返回。不要为测试确认卸载或停用系统组件。

本仓库只维护桌面。设备控制、自动唤醒和默认桌面修复由外部控制器负责。

## 许可

[MIT](LICENSE) · [字体许可](launcher/FONT-LICENSE-OFL.txt) · [图标许可](launcher/ICONS-LICENSE-FLUENT-EMOJI.txt)
