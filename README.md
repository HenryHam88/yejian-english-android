# 页间 · 从一篇文章学英语（Android）

围绕一篇英文文章完成「阅读 → 闪卡 → 翻译 → 练习」。已完成 **阶段 1 · 学完一篇**、**阶段 2 · 使用自己的材料**（PDF/Word/OCR 导入与校对、考试词库框架与自导词表、跨来源策略、整库加密备份恢复）。验收见 docs/STAGE1.md、docs/STAGE2.md。

## 技术栈
Kotlin 2.5 · Jetpack Compose（Material 3 定制极简素色主题）· Room（KSP）· Coroutines/Flow · OkHttp · Kotlinx Serialization · JUnit 5。
AGP 9.5.3 / Gradle 9.9.3 / JDK 17 / compileSdk 37.1 / minSdk 26。

## 构建
```bash
source env.sh            # 本机路径：JDK 17 与 Android SDK
./gradlew testDebugUnitTest
./gradlew assembleDebug  # app/build/outputs/apk/debug/app-debug.apk
```

## 结构
```
app/src/main/java/app/yejian/english/
  domain/   纯 Kotlin 领域逻辑（可 JVM 单测）
    text/        粘贴导入清理（可撤销）、英文分句（Dr. / 3.5% / U.S.）
    article/     文章版本、稳定句段 ID、合句/拆句/改句、锚点重映射
    dict/        可扩展本地词典接口 + 内置基础词典（自编示例数据）、词形还原、短语优先查词
    lookup/      点词协调：本地即时 + AI 异步补义、授权、(版本,区间,语境,模型,提示版本) 缓存、防竞态
    cards/       完整候选清单 + AI 重点叠加、勾选状态、考点/考法分离去重、幂等批次/重试/撤销
    srs/         本地 FSRS-5 调度（默认 90% 保留率）、四类队列、撤销
    strategy/    C+D 策略继承链（本次→锁定词项→文章/词库→全局）
    suggestion/  加练建议确认闸门
    events/      可去重学习事件表（示例/撤销不计入正式统计）
    translation/ 分粒度草稿、结构化批改硬校验（防泄题）、两轮对照、质疑不计错
    layout/      浮层防遮挡定位
  ai/       OpenAI 兼容客户端（未真实联调）+ fake/ 明确标注的本地测试替身
  data/     Room 数据库与仓库（本地优先）
  ui/       Compose 界面：今天 / 文章 / 词库 / 设置；文章内 阅读 / 闪卡 / 翻译 / 练习
```

## 视觉
不使用旧原型绿色。浅色：纸白 #FAF9F6、正文炭黑 #181817、次级 #575652、细线 #E6E4DD、选词米砂 #EFE7D6、警示陶土 #B44C38（始终配图标+文字）。
深色：炭墨 #131312、浮层 #1C1C1A、正文米白 #EDEDEA。英文正文衬线 21sp / 行高 1.65（可调）。

## 说明
- 内置词典为自编示例数据，CET-4/6、TEM-4/8 考试词库待接入授权数据。
- AI 能力在阶段 1 只通过本地测试替身验证（正常/慢响应/乱序/泄题/断网），尚未与真实服务联调。
- 需求文档应放在 `docs/PRD-v1.0.md`（待补，见 docs/README.md）。
