<div align="center">

# 页间 · 从一篇文章学英语

**围绕一篇英文文章，阅读、查词、做闪卡，再用单词游戏复习。**

[![Release](https://img.shields.io/github/v/release/HenryHam88/yejian-english-android?color=8FA68B&label=release)](https://github.com/HenryHam88/yejian-english-android/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/HenryHam88/yejian-english-android/total?color=A3B1BD)](https://github.com/HenryHam88/yejian-english-android/releases)
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-8FA68B)](#下载)

</div>

页间是一个 Android 英语学习应用。导入一篇英文文章后，按「阅读 → 闪卡 → 翻译 → 练习」学完，再用「单词闯关」复习。内置离线词典和考试词表，文章、学习记录和设置都只保存在本机。

## 截图

<table>
  <tr>
    <td align="center"><img src="screenshots/articles-light.png" width="190"><br><sub>文章书架</sub></td>
    <td align="center"><img src="screenshots/reader-popup-light.png" width="190"><br><sub>阅读与查词</sub></td>
    <td align="center"><img src="screenshots/flashcards-candidates-light.png" width="190"><br><sub>候选词与制卡</sub></td>
    <td align="center"><img src="screenshots/flashcard-light.png" width="190"><br><sub>闪卡</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/translate-mistranslation-light.png" width="190"><br><sub>翻译批改</sub></td>
    <td align="center"><img src="screenshots/game-play-light.png" width="190"><br><sub>单词闯关</sub></td>
    <td align="center"><img src="screenshots/vocab-light.png" width="190"><br><sub>词库</sub></td>
    <td align="center"><img src="screenshots/v1022/voice-top-light.png" width="190"><br><sub>设置 → 语音</sub></td>
  </tr>
</table>

## 主要功能

**文章与阅读**
- 文章按学习空间放在书架上，可以搜索、按状态筛选、排序、置顶，也能长按批量处理
- 导入方式有粘贴文本、网页链接、PDF、Word 和图片 OCR，入库前可以预览和校对
- 阅读时点一个词弹出查词面板：本地词典释义、音标、发音，可以标记「认识」「不懂」，也可以加入闪卡
- 点词可以自动查这个词在本句里的意思（需要配置模型）
- 阅读筛选有「全部」「隐藏熟词」「只看标记不懂」，标成认识的词在别的文章里也会算作熟词
- 字号、行距等阅读排版可调

**闪卡与复习**
- 在「闪卡」页从文章候选词里挑词制卡，可以只看 AI 挑出的重点词，也可以看全部
- 同一个考点在不同文章里只建一张卡
- 复习按 FSRS 安排，分为「今天到期」「本文新卡」「本文到期」「自由练习」
- 目标保留率在「设置 → 复习策略」里改

**翻译与练习**
- 「翻译」页按句或按段写译文，模型批改后标出误译、漏译的位置，不直接给答案；改译后可以再交一次
- 「练习」页有三种题型：换句考同义、翻译错因再练、整篇阅读

**单词游戏**
- 「单词闯关」按每关 10 个词分关，「自由模式」可以自己选词和规则
- 单词卡片往下落，在危险线之前输入英文单词；部分卡片显示配图
- 可以花分买「提示」，每按一次多显示一个字母；「读音」朗读当前卡片并短暂高亮
- 开局红心可选 1 / 3 / 5 / 10 / 无限或自定义
- 配图可以提前生成，也能导出、导入配图包；被替换或删除的图在回收站保留 7 天

**语音**
- 「设置 → 语音」分别设置朗读和语音识别，可选系统、DeepSeek 或 OpenAI 兼容的自定义服务
- 朗读可以选音色、调语速，有「试听一句」、连接测试和语音缓存
- 文章查词、闪卡和游戏「读音」都用这里的设置；朗读失败时改用系统朗读，并提示原因

**AI 模型与提示词**
- 「设置 → AI 模型」里添加服务商、填密钥、拉取模型，再给通用文本、翻译批改、视觉理解、生图分别选模型
- 提示词可以自己改，支持多版本、试运行和启用；生图提示词是一整段可以编辑的模板
- 「请求统计」按模型统计发出的请求数
- AI 配置可以加密导出、导入

**数据**
- 内置 ECDICT 离线词典和 11 套考试词表，也可以导入自己的词表
- 「数据与备份」导出、导入加密备份
- 密钥存在本机的 Android Keystore 里，不进备份
- 外观可选跟随系统、浅色或深色

## 下载

从 [Releases](https://github.com/HenryHam88/yejian-english-android/releases/latest) 下载最新的 APK。

| 安装包 | 适用设备 |
| --- | --- |
| `yejian-english-<版本>.apk` | Android 手机和平板 |

需要 Android 8.0 及以上。第一次安装要允许「安装未知来源应用」。新版本可以直接覆盖安装，数据会保留。

<details>
<summary>签名证书指纹</summary>

```
SHA-256: 49:c7:7d:c3:7e:f5:54:68:d0:cd:0f:52:9f:97:5f:76:58:80:37:c1:27:3d:32:80:c7:b0:fa:de:59:52:95:fa
```

用 `apksigner verify --print-certs <apk>` 核对。
</details>

## 快速开始

1. 准备一个模型服务的 API Key，例如 [DeepSeek 开放平台](https://platform.deepseek.com/)。不配置也能阅读、用本地词典查词和复习。
2. 打开「设置 → AI 模型」，添加服务商、填写密钥，点「拉取模型」，再给各个用途选模型。
3. 要用 DeepSeek 朗读或识别，在「设置 → 语音」里填写密钥，也可以从 AI 配置导入。
4. 在「文章」页点「导入」，加入一篇文章开始学习。

## 隐私与数据

- 文章、卡片和学习记录只存在本机。
- 密钥存放在 Android Keystore 里，不写进日志，也不进备份。
- 文章内容只会发给你自己配置的服务商。

## 常见问题

<details>
<summary>点「试听一句」或游戏里的「读音」没有声音？</summary>

先升级到 v1.0.22，这一版修了 DeepSeek 朗读不出声的问题。如果还是没声音，看看手机的媒体音量是不是 0。
</details>

<details>
<summary>「录一句试试」提示「请先选择服务商」？</summary>

在「设置 → 语音」的「语音识别」里选一个服务商。选 DeepSeek 时，如果朗读那边已经配好，会自动沿用。
</details>

<details>
<summary>练习题和配置的模型没关系？</summary>

目前练习题还没有使用配置好的模型出题，之后的版本会处理。
</details>

## 从源码构建

需要 JDK 17 和 Android SDK。

```bash
git clone https://github.com/HenryHam88/yejian-english-android.git
cd yejian-english-android
source env.sh              # 本机的 JDK 与 Android SDK 路径，按需修改
./gradlew testDebugUnitTest
./gradlew assembleRelease  # app/build/outputs/apk/release/app-release.apk
```

## 文档

- [CHANGELOG.md](CHANGELOG.md)：更新日志
- [docs/UI-DESIGN.md](docs/UI-DESIGN.md)：界面设计说明
- [docs/](docs/)：早期阶段的验收记录

## 词典与词表来源

内置词典和考试词表来自开源项目：ECDICT（MIT）、KyleBing/english-vocabulary（BSD-3-Clause）、mahavivo/english-wordlists（只取专四 / 专八词头）。详见 [app/src/main/assets/dict/LICENSES.md](app/src/main/assets/dict/LICENSES.md)。

## 许可证

本仓库目前没有附带许可证文件。
