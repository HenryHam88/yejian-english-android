# 阶段 2 验收记录 · 使用自己的材料

自动化 = JVM 单元测试（AI/OCR 使用明确标注的本地替身）；“真机未验证”指未在设备上走通 UI。

## 阶段 1 补齐
- §2 贯穿短文四句原文（DemoAndBindingTest.demoIsPrdSection2 / demoPhrasesResolve / demoCandidates）
- AI 重点排序改为 LaunchedEffect 协程异步 + 加载状态（移除 runBlocking）
- 收进本文绑定 规范词/短语 + 词性 + 明确 senseId，无法确定标“待确认义项”并进入待判断（DemoAndBindingTest.bindingUsesAiSenseOrMarksPending）

| 编号 | 状态 | 证据 |
|---|---|---|
| A01 PDF/Word 导入、页质量、选页、仅扫描页 OCR、按原页插回、双栏顺序、.doc 兼容路径、失败不生成空文章 | 逻辑自动化通过；PDF 文字层提取（pdfbox-android）与页面渲染为设备代码，真机未验证 | ImportTest.classifyAndOrder / ocrOnlySelectedScannedPagesWithDisclosure / mergeByOriginalPageNoDup / twoColumnOrder / docxParagraphsHeadingsLists / legacyDocAndEmptyDocsNeverCreateEmptyArticle |
| A01 独立 OCR 协议（POST …/tools/ocr，multipart file+filename+purpose，无 model/提示词，前导空白，0 基 index→用户页码，页数/页序/缺页核对） | 协议拼装自动化通过；未与真实 DeepSeek 联调 | ImportTest.deepSeekMultipartProtocol / ocrResponseLeadingWhitespaceZeroBasedIndex |
| A02 对照校对：页眉页脚、断词、跨页断句、重复行；人工修改保留 | 自动化通过 | ImportTest.proofreadFixesAndManualPreserved |
| A03 只重试失败页、重试前展示与人工改动差异、重试不重复入库；长文分批/取消/恢复；重复导入提示 | 自动化通过 | ImportTest.fakeOcrFailedPagesRetryOnly / batchProgressCancelResume / duplicateImportDetected |
| A04 Dr. Lee / 3.5% 不误切；合句后改句旧卡与译稿可追溯不错绑 | 自动化通过 | ImportTest.a04SplitAndEditAfterMergeKeepsTrace，TextAndArticleTest |
| A15 逐段/逐句切换、断网、进程重启恢复，失败不计错、不自动补发 | 自动化通过 | TranslationRecoveryTest.switchGranularityOfflineRestartRecover |
| A19 四套考试词库框架：浏览/检索/状态筛选/勾选制卡、成员与掌握分离、跨库共享进度、考试标签；全部标注“演示样本 · 待接入正式授权词库” | 自动化通过；UI 真机未验证 | VocabTest.examBanksAreLabelledDemo / searchFilterAndSharedProgress |
| A20 自导词库：粘贴/TXT/CSV/TSV/xlsx/PDF/Word，编码/分隔符/表头/列识别，保留 rule out，预览新增/合并/冲突/跳过/失败，重试失败行、错误清单、撤销本批、重复导入不重置进度、AI 补全不覆盖原注 | 自动化通过（AI 识别为接口+合并规则，未接真实服务） | VocabTest.* |
| A28 跨来源策略（全局自适应、文章限理解、六级加拼写、address 动/名词义） | 自动化通过 | StrategyCrossSourceTest.addressAcrossSources / progressSharedPerModeAndIndependentSpelling |
| A29 锁定词项、临时单次卡型、恢复继承不删历史、排除旧项时提示缺少的拼写卡 | 自动化通过 | StrategyCrossSourceTest.lockSessionAndRestoreInheritance |
| A33 加密备份导出（PBKDF2WithHmacSHA256 + AES-256-GCM、白名单范围、不含密钥、可选附件、空间不足/权限失效不破坏旧备份、回读校验） | 自动化通过；SAF 流程真机未验证 | BackupTest.roundTripExcludesSecrets / wrongPasswordCorruptVersion / exportVerifiesAndNeverBreaksOldBackup |
| A34 整库恢复（隔离区校验、预览差异、先快照、二次确认、原子替换、中断回滚、回退上一次、重复恢复不翻倍、保留到期时间、提醒重配 AI） | 自动化通过（Room 事务实现真机未验证） | BackupTest.restoreSnapshotConfirmRollbackUndoAndNoDoubling / relationWarnings |

allowBackup="false" 已在 AndroidManifest.xml 设置。
