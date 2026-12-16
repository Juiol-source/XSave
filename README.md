<div align="center">
  <img src="docs/icon.png" width="132" alt="X存（XSave）App 图标">
  <h1>X存 · XSave</h1>
  <p><strong>把 X（Twitter）上的视频和 GIF，轻轻一点，存进手机相册。</strong></p>
  <p>一款轻量、开源的 Android X（Twitter）视频 / GIF 保存工具</p>

  <p>
    <a href="../../releases/latest"><img src="https://img.shields.io/badge/Download-APK-8B5CF6?style=for-the-badge&logo=android&logoColor=white" alt="下载 APK"></a>
    <img src="https://img.shields.io/badge/Version-v2.1-22C55E?style=for-the-badge" alt="版本 v2.1">
    <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 10 及以上">
    <img src="https://img.shields.io/badge/License-GPL--3.0-3B82F6?style=for-the-badge" alt="GPL-3.0 开源许可">
  </p>

  <p>
    <a href="#快速开始">快速开始</a> ·
    <a href="#功能亮点">功能亮点</a> ·
    <a href="#下载与校验">下载与校验</a> ·
    <a href="#常见问题">常见问题</a> ·
    <a href="#从源码构建">从源码构建</a>
  </p>
</div>

---

## 这是什么？

**X存（XSave）** 是一款专门为 Android 打造的开源小工具。它可以把 **X（原 Twitter / 推特）公开推文里的视频和 GIF** 解析出来，并保存到你的手机相册。

在 X 里看到喜欢的视频或动图，点「分享 → 复制链接」，回到 X存粘贴链接并解析，再选择「保存视频」或「保存 GIF」即可。整个过程 **无需登录 X 账号**，不用在电脑上安装额外软件，也不用记任何命令，打开应用就能用。

> 无论你想找的是 **推特视频下载、Twitter 视频保存、X GIF 下载、推特动图保存到手机**，还是 **X 视频转 GIF**，X存都把这件事做得足够简单。

> **一句话记住它：** 复制 X 链接 → 粘贴到 X存 → 选择原画质 MP4 或动画 GIF → 相册里见。

## 功能亮点

| 功能 | 说明 |
| --- | --- |
| **免登录解析** | 只解析公开推文，无需 X 账号、无需输入密码，也不用配置 Cookie。 |
| **原画质视频** | 推文中的普通视频直接保存为 MP4，保留原始清晰度。 |
| **真正的 GIF** | 推文里的动画 GIF 会保存为真正的 `.gif` 动画文件，而不只是改了后缀。 |
| **视频转 GIF** | 普通视频也可以一键转成 GIF，最长支持 30 秒，告别静止截图。 |
| **通用 MP4** | 针对 X 特殊的 `tweet_video` 容器自动重新封装为标准 MP4，方便在微信等应用里分享。 |
| **分享直达** | 支持在 X 的分享菜单里直接选择「X存」，也可以把推文链接直接交给应用解析。 |
| **多种链接识别** | 自动识别 `x.com`、`twitter.com`、手机版以及常见第三方镜像分享链接。 |
| **多媒体逐项保存** | 一条推文里包含多个视频或 GIF 时，会列出全部可用媒体，逐个选择保存。 |
| **进度通知** | 下载、GIF 转换、写入相册都在前台服务中完成，状态栏实时显示进度和结果。 |
| **相册直存** | 通过系统 `MediaStore` 写入相册，无需申请整个存储空间的读写权限。 |

## 快速开始

### 1. 安装应用

点击下方的下载入口，安装 `XSave-v2.1.apk`：

**[⬇️ 下载 X存 APK](../../releases/latest)**（推荐，前往 GitHub Releases）

也可以直接下载仓库内的安装包：[apk/XSave-v2.1.apk](apk/XSave-v2.1.apk)。

系统要求：**Android 10 及以上**（minSdk 29）。首次安装时，按系统提示允许「安装未知来源应用」；首次保存时允许通知权限即可。

### 2. 复制推文链接

在 X 中打开一条公开推文，点击 **分享 → 复制链接**。

支持粘贴以下形式的链接（https:// 可以省略）：

- `https://x.com/<用户名>/status/<推文ID>`
- `https://twitter.com/<用户名>/status/<推文ID>`
- `https://mobile.x.com/...`、`https://www.twitter.com/...`
- `fxtwitter.com`、`vxtwitter.com`、`fixupx.com`、`fixvx.com`、`nitter` 等镜像站链接

### 3. 粘贴、解析、保存

打开「X存」，点击 **粘贴**，再点 **解析**。预览区会显示推文作者、内容和可用媒体，按需选择：

- **保存视频**：把普通视频保存为原画质 MP4
- **保存 GIF**：把 GIF 推文保存为动画 GIF
- **通用 MP4**：把 GIF 推文重新封装成标准 MP4，方便微信分享
- **转成 GIF**：把普通视频转换为 GIF

### 4. 在相册里查看

保存完成后，打开系统相册里的 **XSaver** 相册即可看到文件：

| 文件类型 | 保存目录 | 相册中显示 |
| --- | --- | --- |
| MP4 视频 | `Movies/XSaver` | 相册 / XSaver |
| GIF 动图 | `Pictures/XSaver` | 相册 / XSaver |

文件名会自动包含作者名、推文 ID 和序号，例如 `author_1234567890_1.mp4`，方便区分和整理。

## 保存选项怎么选？

| 你遇到的内容 | 推荐选项 | 得到的结果 |
| --- | --- | --- |
| 普通视频，想保留最好画质 | **保存视频** | 原画质 MP4 |
| 普通视频，想做表情包或动图 | **转成 GIF** | 最长 30 秒的动画 GIF，无声音 |
| 推文本身就是 GIF | **保存 GIF** | 真正的动画 GIF |
| GIF 推文，想发给微信好友 | **通用 MP4** | 重新封装的标准 MP4，兼容性更好 |

> **GIF 转换说明：** 时长上限为 30 秒；10 秒以内的短片最长边最高 480px、约 12.5 fps，较长视频最长边 360px、约 10 fps。GIF 格式本身不包含声音，画面长度和帧率会自动适配。

## 下载与校验

| 文件 | 位置 | 大小 | SHA-256 |
| --- | --- | --- | --- |
| 主程序 APK | [apk/XSave-v2.1.apk](apk/XSave-v2.1.apk) | 约 1.67 MB | `75CAC947D3E3D1415451A0BA3292426FE8201D86D84EFF1D0D020B93AB33CC9C` |
| 源码压缩包 | [archive/XSave-source-v2.1.zip](archive/XSave-source-v2.1.zip) | 约 4.46 MB | `865F130951C807E2A1A22F22F57924CCDB450838C174DBE4E36F9FB962E43B6C` |

下载后可以在 PowerShell 中校验安装包：

```powershell
Get-FileHash .\XSave-v2.1.apk -Algorithm SHA256
```

在 Linux / macOS 中：

```bash
sha256sum XSave-v2.1.apk
```

哈希值与上表一致，说明文件完整且未被改动。

## 常见问题

**Q：需要登录 X / Twitter 账号吗？**

不需要。X存只处理公开推文，不要求登录，也不保存账号信息。

**Q：为什么有时候解析失败？**

常见原因有：推文已删除或设为私密、链接不完整、推文里没有视频或 GIF、网络无法访问 X 的公开接口、公开解析服务临时受限。可以确认推文能公开访问后重试，或者换用分享菜单直接发送给「X存」。

**Q：国内网络可以直接使用吗？**

应用本身不检测 VPN，但解析和下载需要访问 X 相关公开接口。国内网络环境通常需要先开启 VPN，并确保手机网络能够正常访问 X。

**Q：应用会上传我的文件或账号信息吗？**

不会。解析、下载、GIF 转码和写入相册都在手机本地完成；应用不要求登录，也不申请读取账号、通讯录或整机存储的权限。

**Q：「保存 GIF」和「通用 MP4」有什么区别？**

「保存 GIF」输出真正的 `.gif` 动画，适合动图场景；「通用 MP4」把 GIF 推文重新封装为标准 MP4，体积和兼容性更适合微信等聊天应用。

**Q：保存后在哪里找文件？**

视频在 `Movies/XSaver`，GIF 在 `Pictures/XSaver`，系统相册中通常会显示为 **XSaver** 相册。部分相册应用需要下拉刷新或重新扫描媒体库。

**Q：为什么视频转 GIF 只有 30 秒？**

这是为了控制手机端逐帧解码、调色板和 GIF 编码的内存占用与耗时。需要保留完整视频时，请直接选择「保存视频」。

## 技术实现

- **解析**：按顺序请求 X 公开 syndication 接口，失败后回退到 FxTwitter 公开 API；界面设置了 10 秒解析超时。
- **下载**：在 `DownloadService` 前台服务中执行，完成后通过 `MediaStore` 写入系统相册。
- **GIF 编码**：用 `MediaMetadataRetriever` / `MediaCodec` 解码视频帧，`ColorQuantizer` 通过中位切分生成 256 色调色板，再由纯 Java 实现的 GIF89a 编码器写出动画。
- **MP4 兼容处理**：针对 X 的非标准 `Twitter-vork mux` 容器，`Mp4Remuxer` 使用 Media3 的 `Mp4Extractor` 提取压缩样本，再用系统 `MediaMuxer` 重新封装为标准 MP4。
- **依赖**：AndroidX Media3 1.11.0、Guava 33.3.1-android 等，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 与 [libs/README.md](libs/README.md)。

## 从源码构建

项目不依赖 Gradle，使用 `build.sh` 直接调用 Android SDK 工具链：

```text
aapt2 → javac → d8 → zipalign → apksigner
```

### 环境要求

- JDK 17+
- Android SDK Platform 35（包含 `android.jar`）
- Android SDK Build-Tools 35（包含 `aapt2`、`zipalign`、`d8.jar`、`apksigner.jar`）
- `bash`、`zip`、`jar`、`keytool`
- 在 aarch64 Linux 上通过 qemu 运行 x86_64 版 build-tools 时，还需要 `qemu-x86_64-static` 和 x86_64 glibc

### 构建命令

```bash
chmod +x build.sh
ANDROID_HOME=/path/to/Android/Sdk ./build.sh
# 输出：XSave-v2.1.apk
```

也可以显式指定输出路径：

```bash
SDK=/path/to/Android/Sdk ./build.sh /path/to/XSave.apk
```

可选环境变量：

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `VERSION_CODE` | `12` | versionCode |
| `VERSION_NAME` | `2.1` | versionName |
| `KS` | `./xsaver-release.jks` | 签名 keystore；不存在时自动生成调试签名 |
| `KS_PASS` | `xsaver2026` | keystore 与 key 密码 |
| `KS_ALIAS` | `xsaver` | key alias |

> 正式发布前，请换成自己的签名证书并妥善保管 keystore；`xsaver-release.jks` 已加入 `.gitignore`。

## 项目结构

```text
.
├── AndroidManifest.xml
├── build.sh                      # 无 Gradle 构建脚本
├── java/com/xsave/app/           # Java 源码
│   ├── MainActivity.java         # 界面、粘贴/分享入口、解析结果展示
│   ├── TwitterParser.java        # X 公开推文解析与镜像链接识别
│   ├── DownloadService.java      # 前台下载服务、相册写入
│   ├── VideoToGifConverter.java  # 视频转 GIF 流程
│   ├── GifEncoder.java           # 纯 Java GIF89a 编码器
│   ├── ColorQuantizer.java       # 中位切分调色板
│   ├── Mp4Duration.java          # MP4 时长读取
│   ├── Mp4Remuxer.java           # X tweet_video 容器重封装
│   └── ...
├── res/                          # 图标、主题、字符串资源
├── libs/xsave-deps.jar           # 合并后的 Media3 / Guava 依赖
├── tests/                        # 主机端纯 Java 测试
├── docs/icon.png                 # 应用图标
├── apk/XSave-v2.1.apk            # 可直接安装的主程序 APK
├── archive/XSave-source-v2.1.zip # 原始源码压缩包
├── THIRD_PARTY_NOTICES.md        # 第三方组件声明
└── LICENSE                       # GPL-3.0
```

## 权限与隐私

X存只申请完成核心功能所需的权限：

- **网络访问**：解析公开推文、下载视频和 GIF 素材
- **前台服务 / 数据同步**：在应用退到后台时继续完成下载、转码和保存
- **通知**：显示下载、转换进度与保存结果

应用使用 `MediaStore` 写入相册，不申请广泛的外部存储读取权限；不需要登录，也不读取 X 账号、通讯录或短信。

## 使用说明

- 本工具只解析公开账号发布的公开推文媒体，请仅保存你有权使用的内容，并遵守所在地区法律法规及平台条款。
- 公开解析接口不在本项目控制范围内，接口变化、推文被删除或网络受限时可能解析失败。
- X 的链接结构和媒体格式可能随时调整，欢迎通过 Issue 反馈无法解析的公开链接（请勿附带隐私内容）。

## 第三方组件与许可

- 本项目以 **GNU General Public License v3.0（GPL-3.0）** 发布，见 [LICENSE](LICENSE)。
- `Mp4Remuxer.java` 的桥接实现参考/改写了 [Piko](https://github.com/crimera/piko) 中的 `Media3GifRemuxer`（GPL-3.0），因此项目整体采用 GPL-3.0。
- 项目依赖 AndroidX Media3、Guava 等 Apache-2.0 组件，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 与 [libs/README.md](libs/README.md)。

## English Overview

**XSave** is a lightweight, open-source Android app that saves videos and GIFs from public X (Twitter) posts directly to your phone's gallery. Copy a post link, paste it into XSave, preview the media, and save it as an original-quality MP4 or a real animated GIF. It also supports share-sheet import, video-to-GIF conversion, and remuxing X's special `tweet_video` files into standard, share-friendly MP4s. No X login is required. Requires Android 10 or newer. Source code is available in this repository and in the `archive/` folder.

---

<div align="center">
  <strong>如果 X存帮到了你，欢迎点一个 ⭐ Star，让更多需要「X / Twitter 视频与 GIF 保存」的人找到它。</strong>
  <br><br>
  <sub>X存 · XSave · 把喜欢的精彩，留在自己的相册里。</sub>
</div>
