# Markdown 编辑器

[下载 v1.4.2（Android 12+）](https://github.com/LittleFFFEI/Markdown_tools/releases/tag/v1.4.2)

简体中文、离线运行的 Android Markdown 编辑器。支持 Android 12 及以上版本。当前版本为 **1.4.2**（versionCode 9）。

## 快速使用

- 新建后直接输入。点文件名看目录和统计，点眼睛看排版，双击预览回到对应源码行。分屏时滚动源码同步预览。
- 底栏可撤销、重做、设置标题、插入公式。点 `+` 查看更多格式。列表、任务和引用支持回车续写。预览中的任务可直接勾选。
- 支持 `$...$`、`$$...$$`、`\(...\)`、`\[...\]`、表格和 Markdown 代码块。宽公式与编号可一起横向滚动。
- 软键盘展开时，按返回先收起键盘。查找、替换、另存为和设置位于右上角更多菜单。可切换主题、字号、自动换行与打开文件时的模式。
- 文件夹图标打开文档库。选定目录后可在 `+` 中新建项目、文件夹和文档。支持导入、按名称筛选、重命名、移动、最近记录和私有废纸篓。
- 支持从文件管理器打开 `.md`、`.markdown`、`.txt`，也可接收其他应用分享的文件或纯文字。
- 公式与表格密集的长文按阅读位置分段预览。跨越较长范围的选择和复制可在编辑区进行。
- 草稿写到应用私有目录，保存时才向外部文档写入编辑内容。仅在显示非空预览时启动 WebView，进入后台约 5 秒后释放预览。

## 构建

Android 端使用 Kotlin、Jetpack Compose、ViewModel 和 StateFlow。预览使用本地 WebView、markdown-it 和 KaTeX。依赖锁定在 `gradle/libs.versions.toml` 与 `preview-web/package-lock.json`。修改网页源码后请先同步打包资源。源码不含签名密钥。正式构建请参考 keystore.properties.example 配置自己的签名。

```powershell
$env:JAVA_HOME='C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"

Push-Location preview-web
npm.cmd ci
npm.cmd test
npm.cmd run build
npm.cmd run check:assets
Pop-Location

.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest
```

预览构建使用 Node.js 22 或更新版本。公式排版测试使用合成示例。

## 文档

- [文档库、最近文件与废纸篓](docs/DOCUMENT_LIBRARY.md)
- [数据与权限](docs/DATA_SAFETY.md)
- [已知限制](docs/KNOWN_LIMITATIONS.md)
- [编辑与预览定位原理](docs/SOURCE_NAVIGATION.md)
- [第三方声明](THIRD_PARTY_NOTICES.md)
