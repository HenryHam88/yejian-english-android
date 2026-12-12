# 页间 · 从一篇文章学英语（Android）

围绕一篇英文文章完成「阅读 → 闪卡 → 翻译 → 练习」。v1.0 三个阶段全部完成：**阶段 1 · 学完一篇**；**阶段 2 · 使用自己的材料**（PDF/Word/OCR 导入与校对、考试词库框架与自导词表、跨来源策略、整库加密备份恢复）；**阶段 3 · 练习、AI 配置、提示词与统计**（三种题型练习、五能力 AI 配置中心、提示词中心、本地学习小结）。A01–A43 逐项验收见 **docs/ACCEPTANCE-MATRIX.md**，分阶段说明见 docs/STAGE1.md、docs/STAGE2.md。

## 技术栈
Kotlin 2.5 · Jetpack Compose（Material 3 定制极简素色主题）· Room（KSP）· Coroutines/Flow · OkHttp · Kotlinx Serialization · JUnit 5。
AGP 9.5.3 / Gradle 9.9.3 / JDK 17 / compileSdk 37.1 / minSdk 26。

## 构建
```bash
source env.sh            # 本机路径：JDK 17 与 Android SDK
./gradlew testDebugUnitTest
./gradlew assembleDebug  # app/build/outputs/apk/debug/app-debug.apk
# 完整回归：./gradlew clean testDebugUnitTest assembleDebug
# 发布副本：releases/yejian-english-v1.0-debug.apk（APK 不入 Git）
```

## 结构
```
app/src/main/java/app/yejian/english/
  domain/   纯 Kotlin 领域逻辑（可 JVM 单测）
    text/        粘贴导入清理（可撤销）、英文分句（Dr. / 3.5% / U.S.）
    article/     文章版本、稳定句段 ID、合句/拆句/改句、锚点重映射
    dict/        可扩展本地词典接口 + 内置 ECDICT 离线英汉词典（约 6 万词 + 4.8 万词组）、词形还原、短语优先查词
    lookup/      点词协调：本地即时 + AI 异步补义、授权、(版本,区间,语境,模型,提示版本) 缓存、防竞态
    cards/       完整候选清单 + AI 重点叠加、勾选状态、考点/考法分离去重、幂等批次/重试/撤销
    srs/         本地 FSRS-5 调度（默认 90% 保留率）、四类队列、撤销
    strategy/    C+D 策略继承链（本次→锁定词项→文章/词库→全局）
    suggestion/  加练建议确认闸门
    events/      可去重学习事件表（示例/撤销不计入正式统计）
    translation/ 分粒度草稿、结构化批改硬校验（防泄题）、两轮对照、质疑不计错
    layout/      浮层防遮挡定位
    importer/ vocab/ backup/   阶段 2：文档导入校对、词库、加密备份恢复
    practice/    阶段 3：换句考同义、翻译错因再练、整篇阅读（覆盖标签、证据回链、报错不计错）
    prompts/     阶段 3：提示词任务、白名单变量纯文本替换、版本/试运行/回滚、按版本隔离缓存
    stats/       阶段 3：学习小结（分子和÷分母和、去重、排除、样本不足、证据下钻）
  ai/       OpenAI 兼容客户端 + ocr/ 独立 OCR 协议 + config/ 五能力配置中心（地址解析、思考映射、分能力测试、错误分类、脱敏诊断、内容数据边界）+ fake/ 明确标注的测试替身
  data/     Room 数据库与仓库（本地优先）、KeystoreVault（凭据仅存 Android Keystore 加密，不入备份）
  ui/       Compose 界面：今天 / 文章 / 词库 / 设置；文章内 阅读 / 闪卡 / 翻译 / 练习
```

## 视觉
完整设计系统与 AI 配置交互说明见 **docs/UI-DESIGN.md**（参考 ham / proma-android / ai-flashcards 的设置原语、渠道配置与连接测试体验）。

不使用旧原型绿色。浅色：纸白 #FAF9F6、正文炭黑 #181817、次级 #575652、细线 #E6E4DD、选词米砂 #EFE7D6、警示陶土 #B44C38（始终配图标+文字）。
深色：炭墨 #131312、浮层 #1C1C1A、正文米白 #EDEDEA。英文正文衬线 21sp / 行高 1.65（可调）。

## 说明
- 内置离线词典与考试词表来自开源项目：ECDICT（MIT）、KyleBing/english-vocabulary（BSD-3-Clause）、mahavivo/english-wordlists（仅取专四/专八词头，释义来自 ECDICT）。详见 app/src/main/assets/dict/LICENSES.md，生成脚本 tools/build_dict.py。
- 内置考试词表：CET-4 4,544 · CET-6 3,991 · TEM-4 8,376 · TEM-8 12,271 · 考研 5,046 · 雅思 5,040 · 托福 10,366 · GRE 7,504 · SAT 4,462 · 高中 3,743 · 初中 1,987（词）。仍可导入个人词表。
- AI 协议通过 OkHttp MockWebServer 联调测试验证；尚未与真实 AI 服务、生图、联网服务联调。
- OCR 按 DeepSeek 官方文档实现：POST https://api.deepseek.com/v1/tools/ocr，multipart 只含 file + purpose，用户只需在「AI 服务 → OCR 解析」粘贴 API Key；按页计费（官方价约 $0.225 / 1000 页）。未填密钥时导入页使用明确标注的本地模拟替身。
- 密钥、服务配置与云端授权永远不进入备份、日志、诊断或模板插值。
- 需求文档应放在 `docs/PRD-v1.0.md`（待补，见 docs/README.md）。

## 学习空间与导入
- **学习空间**：文章按空间归类（内置「默认空间」不可删除；自定义空间可新建/重命名/删除，删除时其中的文章自动移回默认空间）。「文章」页顶部为空间标签栏（全部 + 各空间 + 管理空间）；今日 / 词库 / 统计页有紧凑的空间筛选。空间只是整理与视图层：跨文章去重与 FSRS 调度仍是全局的。
- **导入页**：独立全屏页面（隐藏底栏），选择「存入空间」后用「粘贴文本 / 导入 PDF / 导入 Word / 图片 OCR」四种方式导入，成功后直接进入该文章的学习空间。文章可在工作区菜单或文章卡片菜单中「移动到空间」。
- 数据库 v1→v2 带迁移（新增 spaces 表与 articles.spaceId，旧数据全部归入默认空间）；备份含 spaces，旧备份可正常恢复。

- **v3 书架式空间**：文章 Tab 是空间书架（全局搜索、继续学习、空间卡片、全部文章），点空间进入详情页（搜索 / 状态筛选 / 排序 / 置顶 / 长按批量移动、标记、删除）；默认空间更名「收件箱」。全局词汇掌握（认识 / 不懂）跨文章减负，阅读可「隐藏熟词 / 只看标记不懂」。数据库 v2→v3 迁移新增文章置顶/阅读状态/最近打开、空间置顶与 word_mastery 表，备份兼容旧版本。
