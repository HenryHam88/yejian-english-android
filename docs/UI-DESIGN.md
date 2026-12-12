# 页间 UI 设计系统与 AI 配置交互（v1.0 UI 升级）

## 参考来源（用户本机项目）
| 来源 | 借鉴点 | 落地位置 |
|---|---|---|
| ham / proma 设置原语（SettingsCard / SettingsRow / SettingsSection / SettingsSegmentedControl / SettingsSecretInput） | 分组标题 + 圆角卡片 + 行间低对比分隔线；分段控制器"底色轨道 + 选中项浮起"；纯黑白中性色阶（前景 #0A0A0A / 次级 45% 灰 / 边框 90% 灰） | ui/DesignSystem.kt：SettingsGroup、SettingsRow、GroupDivider、Segmented |
| ham ChannelForm | 供应商预设一键填地址、"预览：最终 URL"、API Key 与测试连接同区、拉取模型 + 手动添加、按模型的思考声明 | AiCenterScreens.kt：预设模板、实际请求地址预览（脱敏）、拉取模型、思考分段 |
| ham ThinkingDefaults / ModelThinkingEditor | 思考"跟随 / 关 / 开 + 档位"，任务级覆盖优先于默认 | 思考模式分段 + 强度；任务级覆盖列表 |
| ham 视觉助手设置 | 独立视觉能力复用已有渠道加密保存的 Key；隐私边界说明 | 跨能力凭据引用复用（Keystore 状态徽章） |
| ai-flashcards llm_settings_page / providers.dart | "添加服务商 → 点一下填好地址 → 只需填密钥、拉取模型"；GET {base}/models（去掉 /chat/completions 后缀，兼容 data/models/纯数组）；出题/解释/伴学分别选模型，可"跟随" | ModelCatalog.kt、ServicePresets；任务级覆盖（点词/制卡/翻译精批/出题） |
| ai-flashcards ConnTestRow / conn_test.dart | 测试按钮 → "正在测试…" → 成功或具体原因 + 下一步；输入改动后旧结果作废 | TestSheet：确认 → 进度 → 分项结果 + 诊断建议 + 复制脱敏诊断；关键字段变化标"需重测" |
| 项目中的双端口 + 路径前缀部署 | 支持自由填写任意 Base URL、端口、路径前缀与完整 Endpoint，各能力可指向同一域名的不同端口 |

## 视觉规范
- 色彩：浅色 #FAF9F6 背景 / #FFFFFF 表面 / #181817 正文 / #575652 次级 / #E6E4DD 细线 / #EFE7D6 选中米砂 / #B44C38 警示；深色 #131312 / #1C1C1A / #EDEDEA / #A3A29C / #2D2D2A / #2E2A22。无绿色。
- 层级：背景 → 1dp 细边框白色卡片（14dp 圆角）→ 选中/强调卡（深色描边）→ 底部弹出表单（20dp 顶角）。
- 组件：YCard、SettingsGroup/Row、Pill（中性/强/米砂/警示/描边五种语气）、StatusBadge、Segmented、ThinProgress、EmptyState、SkeletonLines（呼吸动效）、StatTile、KeyValue、SheetTitle。
- 无障碍：触控 ≥48dp；分段控件带 Role.Tab + selected 语义；进度条带文字描述；统计指标提供 contentDescription 文字等价。

## 学习空间与导入页
文章页顶部胶囊标签栏（全部 / 默认空间 / 自定义空间 + 计数 / 管理空间底部面板）；导入为独立全屏路由，分段控件切换四种来源，顶部「存入空间」选择器可内联新建空间。工作区顶栏副标题显示所属空间，菜单可移动文章。今日/词库/统计使用同一胶囊筛选。
