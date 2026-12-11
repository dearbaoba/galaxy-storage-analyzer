# Galaxy Storage Analyzer

Android 存储分析、应用管理、权限查看和文件清理。界面为中文。

当前版本 **1.0.13**（versionCode 113）。安装包在 [Releases](https://github.com/dearbaoba/galaxy-storage-analyzer/releases)。

## 能做什么

- 查看主存储、应用占用、图片、视频、音频、下载和文档。读不到的范围标成不完整，不把 0 写成已扫完。
- 应用列表、权限分组、非必要权限提示，以及安装来源对照。商店结果只保留核验过的页面。
- 文件可移入回收站。下载目录里的安装包等非媒体文件不能进回收站时，改为请系统确认永久删除。
- 已授权文件夹只在「我的」里添加或撤销。文件页只显示这些文件夹里读到的文件。
- Shizuku 可选。连上后一次扫描 `Android/data` 和 `Android/obb`。不扫描其他应用的 `/data/user/0`，也不要求 root。

## 源码位置

应用工程在 [`android/phone-storage-analyzer`](android/phone-storage-analyzer)。

包名：`com.dearbaoba.phonestorageanalyzer`  
最低系统：Android 12（minSdk 31）  
编译：compileSdk 35

## 本地构建

需要 JDK 17 和 Android SDK 35。工程没有自带 Gradle Wrapper，使用本机 Gradle 8.11 或更新版本：

```bash
cd android/phone-storage-analyzer
gradle :app:assembleFullvisRelease
```

产物在 `app/build/outputs/apk/fullvis/release/`。不要提交 `local.properties` 或 `build/`。

## 权限

使用情况访问、所有文件访问、媒体管理和安装未知应用都是按功能单独申请。拒绝后对应能力不可用，其余结果仍保留。Shizuku 可随时在 Shizuku 里撤回。
