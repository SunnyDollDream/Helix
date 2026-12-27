export const TERMINAL_STATUSES = new Set([
  'COMPLETED',
  'NEED_HUMAN_REVIEW',
  'FAILED',
  'CANCELLED'
]);

export function isTerminalStatus(status?: string | null): boolean {
  return !!status && TERMINAL_STATUSES.has(status);
}

export function formatTokens(n?: number | null): string {
  const val = Number(n ?? 0);
  if (val >= 1_000_000) return `${(val / 1_000_000).toFixed(2)}M`;
  if (val >= 1_000) return `${(val / 1_000).toFixed(1)}k`;
  return String(Math.round(val));
}

export function formatDuration(ms?: number | null): string {
  const val = Number(ms ?? 0);
  if (val <= 0) return '0s';
  if (val < 1000) return `${val}ms`;
  const sec = val / 1000;
  if (sec < 60) return `${sec.toFixed(1)}s`;
  const min = Math.floor(sec / 60);
  const rem = Math.round(sec % 60);
  return `${min}m ${rem}s`;
}

export function formatDateTime(iso?: string | null): string {
  if (!iso) return '-';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso.replace('T', ' ').slice(0, 19);
  const pad = (v: number) => String(v).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

export function formatShortTime(iso?: string | null): string {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso.slice(11, 19);
  const pad = (v: number) => String(v).padStart(2, '0');
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function formatPercent(rate?: number | null): string {
  return `${(Number(rate ?? 0) * 100).toFixed(1)}%`;
}

export function taskStatusLabel(status?: string | null): string {
  const map: Record<string, string> = {
    CREATED: '已创建',
    ANALYZING: '根因诊断中',
    PLANNING: '方案规划中',
    WAITING_CONFIRMATION: '待人工审批',
    IMPLEMENTING: '编码实现中',
    TESTING: '沙箱测试中',
    REPAIRING: '自动修复中',
    REVIEWING: '代码审查中',
    NEED_HUMAN_REVIEW: '待人工介入',
    COMPLETED: '已完成',
    FAILED: '执行失败',
    CANCELLED: '已取消'
  };
  return (status && map[status]) || status || '未知';
}

export function taskStatusTone(
  status?: string | null
): 'brand' | 'success' | 'warning' | 'danger' | 'neutral' {
  switch (status) {
    case 'COMPLETED':
      return 'success';
    case 'WAITING_CONFIRMATION':
    case 'NEED_HUMAN_REVIEW':
    case 'REPAIRING':
      return 'warning';
    case 'FAILED':
      return 'danger';
    case 'CANCELLED':
      return 'neutral';
    default:
      return 'brand';
  }
}

export function taskTypeLabel(taskType?: string | null): string {
  const map: Record<string, string> = {
    AUTO_REPAIR: '自动修复',
    DIAGNOSE_ONLY: '仅定位根因',
    TEST_GEN: '单测补充',
    CONFLICT_RESOLVE: 'AI 冲突消解'
  };
  return (taskType && map[taskType]) || taskType || '维护任务';
}

export function agentRoleLabel(role?: string | null): string {
  const map: Record<string, string> = {
    QUERY_REWRITER: '查询改写 (Code-HyDE)',
    DIAGNOSIS: '诊断分析 Agent',
    PLANNER: '方案规划 Agent',
    CODER_REPAIR: '实现与修复 Agent',
    REVIEWER: '独立代码审查 Agent',
    GLOSSARY_EXTRACTOR: '术语词表自学习'
  };
  return (role && map[role]) || role || 'Agent';
}

export function riskLevelLabel(level?: string | null): string {
  const map: Record<string, string> = {
    LOW: '低风险',
    MEDIUM: '中风险',
    HIGH: '高风险'
  };
  return (level && map[level]) || '未评定';
}

export function detectMonacoLanguage(filePath?: string | null): string {
  if (!filePath) return 'plaintext';
  const lower = filePath.toLowerCase();
  if (lower.endsWith('.java')) return 'java';
  if (lower.endsWith('.xml') || lower.endsWith('.pom')) return 'xml';
  if (lower.endsWith('.yml') || lower.endsWith('.yaml')) return 'yaml';
  if (lower.endsWith('.json')) return 'json';
  if (lower.endsWith('.sql')) return 'sql';
  if (lower.endsWith('.md')) return 'markdown';
  if (lower.endsWith('.properties')) return 'ini';
  if (lower.endsWith('.ts') || lower.endsWith('.tsx')) return 'typescript';
  if (lower.endsWith('.js') || lower.endsWith('.jsx')) return 'javascript';
  return 'plaintext';
}
