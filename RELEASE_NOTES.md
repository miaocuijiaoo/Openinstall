# Openinstall v8.5.1 更新说明

**版本名：** 8.5.1-compare  
**versionCode：** 1000001602  
**发布日期：** 2026-12-16

## 新增

- **旧版本对比**：安装 APK 时，确认框会自动对比设备上已安装的版本和待安装 APK 的版本
  - 版本行显示：`已安装版本 → 新版本`（例如 `7.3-norecurse → 8.5.1-compare`）
  - 状态行显示：`升级` / `降级` / `相同版本` / `新安装`
  - 降级和签名冲突会用红色提示
- **签名校验提示**：对比新旧安装包的签名证书
  - 一致：`签名 一致`
  - 不一致：`签名 不一致，无法覆盖安装`
  - 版本判断仍基于 versionCode，版本行只展示 versionName，界面更简洁

## 变更

- 版本号规则：versionCode 递增到 `1000001602`，版本名 `8.5.1-compare`
- 确认框版本显示去掉括号中的 versionCode，只保留版本名（versionName 为空时才回退显示 versionCode）
- 同步更新模块 `module.prop`、预构建 APK 和 README

## 文件校验

- 文件：`Openinstall.apk`
- 大小：37255 字节
- SHA-256：`a75750de522bb18c10fb84f5bf7a6613b3ed03bf1f013ff7be25b3530a762a28`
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

## 更新历史

### v8.5 — 2026-12-16

- 确认框新增旧版本对比：已安装版本 → 新版本
- 显示升级 / 降级 / 相同版本 / 新安装
- 增加签名一致性检查，不一致时提示无法覆盖安装
- versionCode: 1000001601

### v8.4 及之前

- 系统 PackageInstaller 替换、确认框、进度与结果页
- 卸载确认、多 APK 分包安装
- 半透明卡片 + 窗口级模糊 + 胶囊按钮 UI
- 30 秒自动取消移除、打开按钮始终显示、进度条加粗等改进
