# Openinstall

开源的 Android 应用安装器，以 **LSPosed 模块** 形式接管系统安装流程。

## 说明

从 v10.0.0-LSP 起，项目**只维护 LSPosed 模块方式**：

- 不再提供 / 维护「核心破解（Core Patch）覆盖系统 PackageInstaller」
- 不再提供 / 维护 Magisk / KernelSU / APatch 模块挂载替换系统安装器的做法
- 旧版 `module/`、`tools/build.sh`、`Openinstall.apk` 已从仓库移除

## 特性

- **LSPosed 接管**：hook system_server 的 `ActivityStarter.execute`，把系统安装 / 卸载确认重定向到 Openinstall 的悬浮页面
- **会话批准**：hook `PackageInstallerSession.checkUserActionRequirement` / `setPermissionsResult` / `generateInfoInternal`，让安装会话无需额外系统确认即可继续
- **ColorOS 适配**：hook `OplusPackageInstallInterceptManager` 的拦截逻辑
- **悬浮确认框**：透明玻璃主题卡片，默认焦点在「取消」；安装完成后自动返回原应用
- **旧版本对比**：升级 / 降级 / 同版本提示与签名一致性校验
- **安装前预检**：版本号、minSDK / targetSDK、分卷与缺件检测、加固状态、新增权限
- **降级记忆 / 安装后删除 APK**：确认框开关，选择会被记住
- **进度与结果**：字节进度条 + 波浪动画；成功后可打开或完成
- **卸载确认**：显示数据大小，支持「保留数据」
- **Miuix 风格设置页**：分组卡片 + HyperOS 风格开关
- **主页**：状态卡、设备 / 系统 / 软件版本、Root 授权状态、待更新检测
- **受信任的应用商店**：二级授权页，支持多个受信任商店的包名与签名校验，走标准安装流程时直接批准
- **GitHub 更新检查**：打开应用自动检测一次，有新版本显示「待更新」；设置页也可手动检查

## 安装

1. 安装 `Openinstall-LSP.apk`
2. 在 LSPosed 中启用模块，作用域选择 **系统框架（system）**
3. 重启设备

> 包名：`com.miaocuijiao.installer`
> 模块入口：`com.openinstall.lsp.Entry`

## 从源码构建

不需要 Gradle，只要 JDK 17+ 和 Android SDK。

```bash
export ANDROID_SDK_ROOT=/path/to/sdk
KEYSTORE=release.jks KEYSTORE_PASS=xxx KEY_ALIAS=xxx ./tools/build-lsp.sh
```

依赖 JAR 位于 `libs/`（libxposed API、hiddenapibypass）。

## 目录结构

```
AndroidManifest-lsp.xml        LSPosed 模块版组件与权限声明
lsp-src/com/openinstall/lsp/   LSPosed 模块入口与 hook
src/com/android/packageinstaller/  应用界面与安装逻辑
  MainActivity.java            主页 / 受信任商店 / 设置 三页宿主
  SettingsActivity.java        Miuix 风格设置页
  TrustedStore.java            多受信任商店签名白名单
  PromptActivity.java          安装确认框
  ProgressActivity.java        进度与结果
  ConfirmActivity.java         系统确认回调页
  UninstallActivity.java       卸载确认
  Installer.java               PackageInstaller 会话
  SessionApprover.java         反射批准会话
res/                           图标、样式、颜色
tools/build-lsp.sh             无 Gradle 构建脚本
```

## 已知限制

- 需要 LSPosed（Zygisk 版可配合 KernelSU / Magisk / APatch 使用），只有 Root 没装 LSPosed 时模块不生效
- 背景模糊依赖 ROM 是否开启跨窗口模糊
- 需要 Android 8.0+（API 26），窗口模糊需要 API 31+

## 许可

GPL-3.0
