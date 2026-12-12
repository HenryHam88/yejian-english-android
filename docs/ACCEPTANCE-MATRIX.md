# 《从一篇文章学英语》v1.0 验收矩阵（A01–A43）

图例：**U** = JVM 单元测试；**M** = OkHttp MockWebServer 真实本地双端口 HTTP 联调；**D** = 需真机/设备验证；**S** = 需真实外部服务（真实 AI 服务/OCR/授权数据）。
状态：✅ 自动化通过　🟡 自动化通过但仍需 D/S 复核　⛔ 外部阻塞

构建命令：`source env.sh && ./gradlew clean testDebugUnitTest assembleDebug`（本机未启动模拟器；无硬件加速）。

| 编号 | 内容 | 状态 | 方法 / 证据（测试类.方法 或 实现位置） | 类型 |
|---|---|---|---|---|
| A01 | PDF/Word 导入、页质量、选页、仅扫描页 OCR、原页插回、失败不生成空文章；独立 OCR 协议 | 🟡 | ImportTest.*，DeepSeekOcr 协议拼装，M: ocrPageOrderAndText；真实 OCR 服务未联调 | U+M / D,S |
| A02 | 对照校对：页眉页脚、断词、跨页断句、重复行；人工修改保留 | ✅ | ImportTest.proofreadFixesAndManualPreserved | U |
| A03 | 只重试失败页、差异展示、长文分批/取消/恢复、重复导入提示 | ✅ | ImportTest.fakeOcrFailedPagesRetryOnly / batchProgress… | U |
| A04 | Dr. Lee / 3.5% 不误切；合句后改句旧卡与译稿可追溯 | ✅ | ImportTest.a04SplitAndEditAfterMergeKeepsTrace，TextAndArticleTest | U |
| A05 | 点词本地即时、短语优先 | 🟡 | LookupTest.phraseFirstWithSwitchBack / localLookupFast | U / D |
| A06 | AI 补义授权、缓存、防串词 | 🟡 | LookupTest.consentRequiredFirst / raceLateResponseDoesNotOverwrite（替身） | U / S |
| A07 | 完整候选 + AI 重点叠加 | ✅ | CardsTest.fullCandidateListThenAiOverlayKeepsSelection | U |
| A08 | 切换保留勾选/隐藏已选数 | ✅ | 同上 | U |
| A09 | 去重：同篇合并、跨篇复用、熟词新义、待判断 | ✅ | CardsTest.sameArticleInflectionsMergeOccurrences / crossArticleDedupAndModeSeparation / ambiguousGoesPending | U |
| A10 | 幂等、单条重试、本批撤销、排除旧项 | ✅ | CardsTest.idempotentRetryUndoAndExclude | U |
| A11 | 闪卡正反面、四档自评、撤销 | 🟡 | SrsStrategyEventsTest.undoRestoresAndFreePracticeNoChange；正面不泄题界面需真机 | U / D |
| A12 | 本地 FSRS、队列、自由练习不改排期 | ✅ | SrsStrategyEventsTest.fsrsMonotonicAndRetention / queues | U |
| A13 | 两轮防泄题翻译批改 | 🟡 | TranslationTest.leakyModelBlocked / twoRoundsCompareAndDispute（替身） | U / S |
| A14 | 草稿粒度与完成范围 | ✅ | TranslationTest.draftsPerGranularity | U |
| A15 | 逐段/逐句切换、断网、重启恢复、失败不计错 | ✅ | TranslationRecoveryTest.switchGranularityOfflineRestartRecover | U |
| A16 | 换句考同义：用户启动、范围/题量/难度、同义校验、"AI 例句"标注不冒充原文、按意思判对、报错换题不计错、答错只生成建议 | ✅ | PracticeTest.a16ParaphraseSameSenseLabelledAndMeaningJudged；UI: PracticeHub（练习页） | U / D(界面) |
| A17 | 翻译错因再练：按错因出新句、独立记录、不复用原句 | ✅ | PracticeTest.a17ErrorRetryNewSentenceSeparateRecord；入口：翻译批改结果"按错因再练" | U / D(界面) |
| A18 | 整篇阅读：覆盖标签（选段/全文）、主旨题须全文、证据回链原文、干扰项理由、答前无解析、报错作废 | ✅ | PracticeTest.a18ReadingCoverageEvidenceAndReport | U / D(界面) |
| A19 | 四套考试词库框架（演示样本） | ⛔ | VocabTest.*；**正式 CET-4/6、TEM-4/8 词表需授权数据** | U / 外部 |
| A20 | 自导词库多格式导入、预览、撤销本批 | ✅ | VocabTest.*（WordListParser） | U |
| A21 | 五能力配置中心：启停、多配置、基础/高级、任务级覆盖优先级、共用配置编辑提醒、草稿 | ✅ | AiConfigTest.a21PriorityDraftsAffectedTasksRetest；UI: 设置 → 服务配置 | U / D(界面) |
| A22 | 双端口 + 路径前缀（同一域名不同端口 + 路径前缀）、完整端点原样发送、HTTPS 默认 | ✅ | AiConfigTest.a22PortsAndPrefixes；M: dualPortNoCrossTalkAndTextPasses / fullEndpointModeVerbatim | U+M / S |
| A23 | 思考模式映射 跟随/关/开 + effort；结果区分 被拒/未证实/已证实 | ✅ | AiConfigTest.a23ThinkingMapping；M: thinkingRejectedUnverifiedVerified | U+M / S |
| A24 | 分能力测试（先确认、严格校验）：文本 went→go 普通/结构化/流式；视觉红三角；OCR 两页 BLUE HARBOR 17 / GREEN HILL 29；生图轮询至可解码；联网结构化结果+来源 URL；仅模型列表不算通过 | 🟡 | M: dualPortNoCrossTalkAndTextPasses / modelListOnlyFails / visionSample / ocrPageOrderAndText / imageAsyncPollingAndTaskIdOnly / webSelfClaimRejected；**真实 AI 服务未联调** | M / S |
| A25 | 错误分类、可行动建议、恢复后重测；关键字段变更→需重测 | ✅ | AiConfigTest.a25FailureClassification；M: httpFailuresAndRecovery | U+M |
| A26 | 凭据 Keystore、界面掩码、不进备份/日志/诊断、换主机端口需重新绑定、内容仅作数据（防注入） | 🟡 | AiConfigTest.a26VaultBindingMaskingDiagnostics；M: credentialRebindRequiredAcrossPort / injectionArticleDoesNotTriggerExfiltration；BackupStage3Test；KeystoreVault 需真机 | U+M / D |
| A27 | 导航结构 | 🟡 | ui/AppRoot.kt | D |
| A28 | 策略继承链与跨来源策略 | ✅ | SrsStrategyEventsTest.strategyChain；StrategyCrossSourceTest.* | U |
| A29 | 加练确认闸门、锁定词项 | ✅ | suggestionGate；StrategyCrossSourceTest.lockSessionAndRestoreInheritance | U |
| A30 | 学习事件表 | ✅ | SrsStrategyEventsTest.eventsDedupDemoUndo | U |
| A31 | 版本化切分与锚点不错绑 | ✅ | TextAndArticleTest.* | U |
| A32 | 浮层防遮挡 | 🟡 | LookupTest.popupPlacement；界面需真机 | U / D |
| A33 | 加密备份导出（含文章策略、锁定词项、自定义提示词；不含密钥/服务配置/云端授权） | ✅ | BackupTest.*；BackupStage3Test.strategiesLocksTemplatesBackedUpSecretsNot；SAF 需真机 | U / D |
| A34 | 整库恢复（隔离校验、快照、原子替换、回滚） | ✅ | BackupTest.* | U / D |
| A35 | 状态恢复 | 🟡 | rememberSaveable / Room 持久化 | D |
| A36 | 无障碍（48dp、语义、图表文字等价） | 🟡 | 实现于各界面；统计 contentDescription=accessibleText | D |
| A37 | 屏幕适配（≥600dp 双栏） | 🟡 | AppRoot | D |
| A38 | 提示词中心：任务分组、基础/高级、变量白名单、纯文本替换、预览、试运行、版本与回滚、按任务恢复内置 | ✅ | PromptsTest.a38VariablesWhitelistAndPlainSubstitution / a38VersionsActivationRollbackRestore；UI: 设置 → 提示词 | U / D(界面) |
| A39 | 自定义模板仍防泄题 | ✅ | PromptsTest.a39LeakyTemplateStillBlocked | U |
| A40 | 缓存按模板版本隔离、历史记录不改写 | ✅ | PromptsTest.a40CacheIsolationAndHistoryUntouched | U |
| A41 | 统计：今天/7天/30天/自选、到期去重、首次回忆、示例/撤销排除、"暂无记录" | ✅ | StatsTest.a41DueDedupAndFirstRecall；UI: 今天 → 学习小结 | U / D(界面) |
| A42 | 翻译/错因重测/阅读指标、选段与全文分开、<5 标"样本不足"、证据下钻 | ✅ | StatsTest.a42TranslationErrorRetestReading | U |
| A43 | 跨日合计 = 分子和 ÷ 分母和（非日均值平均）；图表文字等价；查看统计不建卡、不发起付费任务 | ✅ | StatsTest.a43SumOfRatiosNotAverage；StatsScreen 只读 | U |

## 汇总
- 43 项全部已实现。**30 项纯自动化通过（✅）**；**12 项自动化通过但仍需真机或真实服务复核（🟡）**：A01、A05、A06、A11、A13、A24、A26、A27、A32、A35、A36、A37；**1 项外部阻塞（⛔）**：A19 需正式授权的考试词表。
- 标有"D(界面)"的 ✅ 项，逻辑已由测试覆盖，界面交互仍建议在真机上走查一次。
- 外部阻塞/待联调：正式授权考试词表（CET-4/6、TEM-4/8）；真实 AI 服务（含双端口 + 路径前缀部署）、真实 OCR、生图、联网服务的线上联调；Android Keystore 与 SAF 文件选择的真机验证。
- 所有 AI 替身在界面中都明确标注"测试替身（非真实 AI）"。

## 学习空间
| 项 | 验证 |
|---|---|
| 空间增删改 / 重名与长度校验 / 默认空间不可删除 | SpaceTest（单元） |
| 删除空间文章回默认空间、移动文章、孤儿空间兜底 | SpaceTest |
| 按空间过滤文章/卡片/统计，跨空间去重不变 | SpaceTest |
| 备份含空间往返、旧备份兼容、损坏空间修复 | SpaceTest |
| v1→v2 迁移保留数据（真实 SQLite） | SpaceMigrationTest |


## 书架式空间、批量管理与轻负担阅读（v3）
| 项 | 验证 |
|---|---|
| 批量移动 / 批量改状态 / 批量删除 | ShelfTest |
| 置顶在前 + 最近学习 / 最近导入 / 名称排序 | ShelfTest |
| 空间置顶顺序、说明校验、书架统计（篇数 / 已完成 / 学习中 / 待复习 / 最近活跃） | ShelfTest |
| 跨空间全局搜索、空间内搜索与状态筛选 | ShelfTest |
| 打开文章：未开始 → 学习中、记录最近打开 | ShelfTest |
| 新字段备份往返、旧 JSON / 旧备份兼容、收件箱默认名 | ShelfTest |
| 跨文章词汇状态、第二篇熟词减负、不懂优先、备份往返与旧备份兼容 | WordMasteryTest |
| 真实 SQLite 迁移 1→2、1→2→3、2→3（保留数据、尊重用户改名、word_mastery 表、列默认值） | SpaceMigrationTest |
