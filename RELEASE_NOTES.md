# Openinstall v9.0.5 更新说明

**版本名：** 9.0.5-settings  
**versionCode：** 1000001905  
**发布日期：** 2026-12-17

## 新增

- **桌面入口与设置页**：桌面出现 Openinstall 图标，可以单独开关各项显示
- **安装前预检**：
  - 版本号、minSDK / 目标 SDK
  - 分卷（split APK）与缺件检测，缺件时禁用安装
  - 加固状态检测（360 / 梆梆 / 壳）
  - 新增权限对比
  - 签名一致性校验
- **降级记忆**：降级或同版本安装时出现「允许降级/同版本覆盖」开关，选择会被记住
- **安装后删除安装包**：确认框可切换；支持 file://、content://、MediaStore 和文档 URI，必要时用 root 兜底
- **卸载增强**：显示应用数据大小，提供「保留数据」选项
- **进度动画**：不确定进度时显示波浪动画

## 变更

- versionCode 递增到 `1000001905`，版本名 `9.0.5-settings`
- 设置页可开关项目：
  - 安装确认框：旧版本对比、签名校验、版本号、minSDK / 目标 SDK、分卷与缺件检测、加固状态、新增权限、允许降级/同版本开关、安装后删除安装包开关
  - 进度与结果：波浪进度动画、结果显示应用信息、复制错误按钮
  - 卸载确认框：数据大小与保留数据
- 新增 `MANAGE_EXTERNAL_STORAGE` 权限声明，用于删除下载目录中的原始 APK
- 设置页显示「所有文件访问权限」状态，点击可跳转系统授权页
- 结果页安装成功但删除失败时给出提示

## 文件校验

- 文件：`Openinstall.apk`
- 大小：53713 字节
- SHA-256：`480025649ee44275a703f4af95c03c911c8c0c7c797c0e7b688c8eb5a36663a8`
- 包名：`com.android.packageinstaller`
- 最低支持：Android 8.0（API 26）

## 安装

```bash
# 方式一：刷入 Magisk / KernelSU / APatch 模块
# 使用 module/ 目录打包成 zip 刷入后重启

# 方式二：手动替换系统应用（需 Root）
mount -o rw,remount /system
cp Openinstall.apk /system/priv-app/PackageInstaller/PackageInstaller.apk
chmod 644 /system/priv-app/PackageInstaller/PackageInstaller.apk
chown root:root /system/priv-app/PackageInstaller/PackageInstaller.apk
rm -rf /data/system/package_cache/*
reboot
```

> 刷入前请确认你 ROM 中系统安装器的包名是否为 `com.android.packageinstaller`。

---

## 历史版本

### v8.5.1 — 2026-12-16

- 旧版本对比：已安装版本 → 新版本，升级/降级/相同版本
- 签名一致性检查
- versionCode: 1000001602

### v8.4 及之前

- 系统 PackageInstaller 替换、确认框、进度与结果页
- 卸载确认、多 APK 分包安装
- 半透明卡片 + 窗口级模糊 + 胶囊按钮 UI
