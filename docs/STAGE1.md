# 阶段 1 验收记录

自动化 = JVM 单元测试（含本地测试替身）；未做真机/模拟器 UI 验证的项注明“真机未验证”。

| 编号 | 状态 | 证据 |
|---|---|---|
| A05 点词本地即时+短语优先 | 自动化通过；真机未验证 | LookupTest.phraseFirstWithSwitchBack / tapParticleAlsoFindsPhrase / adjustBoundary / commonWords / localLookupFast(<200ms) |
| A06 AI 补义授权、缓存、防串词 | 自动化通过（替身） | LookupTest.consentRequiredFirst / rememberAndRevokeAndServiceChange / localOnlyNeverCalls / raceLateResponseDoesNotOverwrite / differentContextsNotSharedCacheButSameHits / offlineNoQueueAndCloseDiscards |
| A07 完整候选+AI 重点叠加 | 自动化通过 | CardsTest.fullCandidateListThenAiOverlayKeepsSelection |
| A08 切换保留勾选/隐藏已选数 | 自动化通过 | 同上 |
| A09 去重：同篇合并、跨篇复用、熟词新义、待判断、预览 | 自动化通过 | CardsTest.sameArticleInflectionsMergeOccurrences / crossArticleDedupAndModeSeparation / ambiguousGoesPending |
| A10 幂等、单条重试、本批撤销、排除旧项 | 自动化通过 | CardsTest.idempotentRetryUndoAndExclude |
| A11 闪卡正反面、四档自评、撤销 | 部分：调度/撤销自动化通过；正面不泄题由 UI 实现，真机未验证 | SrsStrategyEventsTest.undoRestoresAndFreePracticeNoChange |
| A12 本地 FSRS、队列、自由练习不改排期 | 自动化通过 | fsrsMonotonicAndRetention / queues |
| A13 两轮防泄题翻译 | 自动化通过（替身） | TranslationTest.leakyModelBlocked / equivalentCorrectTranslationAccepted / polishVsSubstantive / twoRoundsCompareAndDispute |
| A14 草稿粒度与完成范围 | 自动化通过 | TranslationTest.draftsPerGranularity |
| A27 导航结构 | 已实现；真机未验证 | ui/AppRoot.kt、ui/ArticleScreens.kt |
| A28 策略继承链 | 自动化通过 | strategyChain |
| A29 加练确认闸门 | 自动化通过 | suggestionGate |
| A30 学习事件表 | 自动化通过 | eventsDedupDemoUndo |
| A31 版本化切分与锚点不错绑 | 自动化通过 | TextAndArticleTest.mergeAndSplitKeepAnchors / editedTextDoesNotMisbind / splitHandlesAbbrevAndDecimals |
| A32 浮层防遮挡 | 算法自动化通过；UI 真机未验证 | LookupTest.popupPlacement |
| A35–A37 状态恢复/无障碍/适配 | 已实现（rememberSaveable、48dp、语义、≥600dp 双栏）；真机未验证 | — |
