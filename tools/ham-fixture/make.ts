// 用 ham 自己的 buildBackup（/workspace/ham/apps/electron/src/main/lib/ai-config-backup/core.ts）生成导入测试用的 ham 备份文件。
// 运行：bun tools/ham-fixture/make.ts
import { buildBackup, type SecretReader } from '/workspace/ham/apps/electron/src/main/lib/ai-config-backup/core'
import { writeFileSync } from 'node:fs'

const enc = (p: string) => 'A::' + Buffer.from(p).toString('base64')
const read: SecretReader = (v) => (v.startsWith('A::') ? { plain: Buffer.from(v.slice(3), 'base64').toString(), prefix: '' } : null)
const files = {
  'channels.json': { version: 3, channels: [
    { id: 'ch-deepseek01', name: 'DeepSeek', provider: 'deepseek', baseUrl: 'https://api.deepseek.com', apiKey: enc('sk-ham-ds-111'), models: [{ id: 'deepseek-flash', name: 'flash', enabled: true }, { id: 'deepseek-v4-pro', name: 'deepseek-v4-pro', enabled: true }, { id: 'old-model', name: 'old', enabled: false }], enabled: true, createdAt: 1, updatedAt: 1 },
    { id: 'ch-claude0001', name: 'Claude', provider: 'anthropic', baseUrl: 'https://api.anthropic.com', apiKey: enc('sk-ant-222'), models: [{ id: 'claude-x', name: 'claude-x', enabled: true }], enabled: true, createdAt: 1, updatedAt: 1 },
    { id: 'ch-qwen000001', name: '通义', provider: 'qwen', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', apiKey: enc('sk-qwen-333'), models: [{ id: 'qwen-vl-max', name: 'qwen-vl-max', enabled: true }], enabled: true, createdAt: 1, updatedAt: 1 },
  ] },
  'web-services.json': {
    search: { provider: 'auto', services: [
      { id: 'deepseek-1', kind: 'deepseek', name: 'DeepSeek 搜索', key: enc('sk-search-444'), enabled: true },
      { id: 'tavily-1', kind: 'tavily', enabled: false },
    ] },
    image: { channels: [
      { id: 'img-sf000001', name: '硅基生图', provider: 'siliconflow', baseUrl: 'https://api.siliconflow.cn/v1', apiKey: enc('sk-img-555'), enabled: true, models: [{ id: 'Kwai-Kolors/Kolors', name: 'Kolors', enabled: true, source: 'preset' }], createdAt: 1 },
      { id: 'img-ds000001', name: '通义万相', provider: 'dashscope', baseUrl: 'https://dashscope.aliyuncs.com', apiKey: enc('sk-wan-666'), enabled: true, models: [{ id: 'wanx', name: 'wanx', enabled: true, source: 'preset' }], createdAt: 1 },
    ], defaultModel: { channelId: 'img-sf000001', modelId: 'Kwai-Kolors/Kolors' } },
    toggles: { x: true },
  },
  'subagents.json': { enabled: true, maxConcurrency: 8 },
  'settings.json': { themeMode: 'dark', agentChannelId: 'ch-deepseek01', agentModelId: 'deepseek-flash', visionRelay: { enabled: true, channelId: 'ch-qwen000001', modelId: 'qwen-vl-max' }, englishLearning: { enabled: true, channelId: 'ch-deepseek01', modelId: 'deepseek-v4-pro' } },
  '@renderer': { selectedModel: { channelId: 'ch-deepseek01', modelId: 'deepseek-flash' } },
}
const now = new Date('2026-12-10T08:30:00.000Z')
const a = buildBackup({ files, read, password: 'ham-pass-123', appVersion: '0.9.40', platform: 'windows', now, iterations: 1000 })
writeFileSync('app/src/test/resources/v1019/ham-backup-encrypted.json', JSON.stringify(a.doc, null, 2))
const b = buildBackup({ files, read, password: null, appVersion: '0.9.40', platform: 'macos', now })
writeFileSync('app/src/test/resources/v1019/ham-backup-nokeys.json', JSON.stringify(b.doc, null, 2))
console.log('keys', a.keyCount, b.keyCount)
