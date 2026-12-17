# Openinstall

开源的 Android 系统应用安装器，用来替换系统自带的 PackageInstaller。

装成系统应用后，点任何 APK 都会由它接管：先弹确认框，用户点「安装」后静默安装，**不需要 Shizuku、不需要 Root 授权器**。

## 特性

- **接管安装请求** — 注册 `VIEW` / `INSTALL_PACKAGE` / `SEND` 意图过滤器，包名占住 `com.android.packageinstaller` 即可
- **自动批准会话** — 拦截系统的 `CONFIRM_INSTALL` 回调，直接批准，不弹系统确认框
- **静默安装** — 走 `PackageInstaller` API，凭 `INSTALL_PACKAGES` 权限（priv-app 授予）
- **确认框** — 显示图标、应用名、包名、大小；默认动作是「取消」，没有超时自动取消
- **旧版本对比** — 覆盖安装时显示「已安装版本 → 新版本」、升级/降级/相同版本，以及签名是否一致（不一致则提示无法覆盖安装）
- **安装前预检** — 版本号、minSDK / 目标 SDK、分卷与缺件检测、加固状态、新增权限、签名校验
- **降级记忆** — 降级 / 同版本安装时出现「允许降级/同版本覆盖」开关，选择会被记住
- **安装后删除安装包** — 确认框可切换安装成功后删除原始 APK（支持 file://、content://、MediaStore 和文档 URI；已声明 `MANAGE_EXTERNAL_STORAGE`，设置页可查看权限状态）
- **进度与结果** — 真实字节进度条 + 波浪动画；成功后可「完成」或「打开」，失败可复制错误信息
- **卸载确认** — `DELETE` / `UNINSTALL_PACKAGE` 也走确认框，显示数据大小并提供「保留数据」选项
- **桌面入口与设置** — 桌面上有 Openinstall 图标，打开后可以单独开关上述所有显示项
- **液态玻璃 UI** — 半透明卡片 + 窗口级高斯模糊 + 胶囊按钮，深色模式自适应
- **零第三方依赖** — 纯 AOSP framework API，13 个 Java 类，约 49 KB

## 设置

桌面上会出现 **Openinstall** 图标，点开是设置页，可以分别开关：

- 安装确认框：旧版本对比、签名校验、版本号、minSDK / 目标 SDK、分卷与缺件检测、加固状态、新增权限、允许降级/同版本开关、安装后删除安装包开关
- 进度与结果：波浪进度动画、结果显示应用信息、复制错误按钮
- 卸载确认框：数据大小与保留数据

设置保存在应用私有的 SharedPreferences 中，修改后下一次弹出确认框即生效；页面底部有「恢复默认」。

## 安装

### 方式一：Magisk / KernelSU / APatch 模块

把 `module/` 打成 zip 刷入，重启。

```bash
cd module && zip -r ../Openinstall-module.zip .
```

模块会把 APK 放到 `/system/priv-app/PackageInstaller/` 并清一次包缓存。

> KernelSU v3.0.0+ 需要先刷元模块；所有版本都要关闭 "Umount modules by default"。

### 方式二：手动替换

```bash
# 需要 root
mount -o rw,remount /system
cp Openinstall.apk /system/priv-app/PackageInstaller/PackageInstaller.apk
chmod 644 /system/priv-app/PackageInstaller/PackageInstaller.apk
chown root:root /system/priv-app/PackageInstaller/PackageInstaller.apk
rm -rf /data/system/package_cache/*
reboot
```

### 刷入前必须确认

```bash
adb shell pm list packages -s | grep -i packageinstaller
adb shell dumpsys package com.android.packageinstaller | grep -E 'versionCode|codePath'
```

**包名必须和你 ROM 里原有的系统安装器一致**，否则系统不会把安装请求派发过来。改包名只需改 `AndroidManifest.xml` 的 `package=` 字段后重新构建。

## 从源码构建

不需要 Gradle，只要 JDK 17+ 和 Android SDK。

```bash
export ANDROID_SDK_ROOT=/path/to/sdk
./tools/build.sh
```

签名（可选）：

```bash
KEYSTORE=release.jks KEYSTORE_PASS=xxx KEY_ALIAS=xxx ./tools/build.sh
```

## 工作原理

| 环节 | 做法 |
|---|---|
| 权限 | `/system/priv-app` + `privapp-permissions-platform.xml` 里的 `com.android.packageinstaller` 条目，授予 `INSTALL_PACKAGES` |
| 静默 | `PackageInstaller.Session.commit()`；框架的 `computeUserActionRequirement()` 见到 `INSTALL_PACKAGES` 就不再要求用户确认 |
| 批准 | 系统要求确认时发 `ACTION_CONFIRM_INSTALL` 给安装器包，反射调用 `@hide` 的 `PackageInstaller.setPermissionsResult(id, true)` |
| 分包 | 多个 APK 用 `setMultiPackage()` + 子会话（`setParentSessionId` 反射调用） |
| 模糊 | `Window.setBackgroundBlurRadius`（API 31+）+ `FLAG_BLUR_BEHIND`，两个通道都请求 |

## 已知限制

- **背景模糊依赖 ROM** — 部分国产 ROM 禁用跨窗口模糊，此时卡片是半透明薄膜，没有模糊
- **没有真实折射** — Android 不给应用读取窗口背后像素的 API，卡片只能做半透明 + 高光
- **需要 API 26+**，窗口模糊需要 API 31+
- **签名会变** — 系统应用的签名与原厂不同，某些 ROM 开了签名白名单校验时需要 Core Patch

## 目录结构

```
AndroidManifest.xml          组件与权限声明
src/.../GlassActivity.java   浮窗基类：窗口模糊、控件工厂
src/.../GlassSheet.java      卡片自绘：薄膜 + 高光
src/.../GlassPillDrawable.java  胶囊按钮
src/.../PromptActivity.java  确认框
src/.../ProgressActivity.java 进度与结果
src/.../Installer.java       PackageInstaller 会话
src/.../SessionApprover.java 反射批准会话
src/.../ConfirmActivity.java 拦截系统确认回调
src/.../UninstallActivity.java 卸载确认
tools/build.sh               无 Gradle 构建脚本
module/                      Magisk 模块模板
```

## 许可

GPL-3.0
