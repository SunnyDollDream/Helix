<template>
  <div class="flex h-full min-h-0 flex-col bg-hx-canvas">
    <!-- Upper scrollable structured collaboration timeline -->
    <div class="flex-1 space-y-3 overflow-y-auto p-4">
      <!-- Live Active Agent Indicator -->
      <div
        v-if="task && !isTerminalStatus(task.status)"
        class="flex items-center justify-between rounded-lg border border-hx-brand/35 bg-hx-brand-soft/60 px-3.5 py-2.5 text-[12.5px]"
      >
        <div class="flex items-center gap-2 text-hx-brand">
          <HelixIcon name="spinner" :size="14" spin />
          <span class="font-medium">
            {{
              taskStore.activeAgentHint
                ? `正在运行：${agentRoleLabel(taskStore.activeAgentHint)}`
                : `当前阶段：${taskStatusLabel(task.status)}`
            }}
          </span>
        </div>
        <div class="flex items-center gap-2 text-[11px] text-hx-t2">
          <span
            class="inline-block h-1.5 w-1.5 rounded-full"
            :class="taskStore.sseConnected ? 'bg-[var(--hx-success)]' : 'bg-hx-t3'"
          />
          <span>{{ taskStore.sseConnected ? 'SSE 实时流已连接' : '同步中' }}</span>
        </div>
      </div>

      <!-- Structured Diagnosis Report Card -->
      <section
        v-if="task?.diagnosis"
        class="rounded-xl border border-hx-border bg-hx-surface p-4"
      >
        <div class="flex items-center justify-between gap-2">
          <div class="flex items-center gap-2">
            <span class="flex h-6 w-6 items-center justify-center rounded-md bg-hx-brand-soft text-hx-brand">
              <HelixIcon name="target" :size="14" />
            </span>
            <h3 class="text-[13.5px] font-semibold text-hx-t1">根因诊断报告 (Diagnosis)</h3>
          </div>
          <span class="tabular-nums rounded-full bg-hx-subtle px-2.5 py-0.5 text-[11px] font-medium text-hx-t2">
            置信度 {{ Math.round((task.diagnosis.confidence || 0) * 100) }}%
          </span>
        </div>

        <ul v-if="task.diagnosis.rootCauses?.length" class="mt-3 space-y-1.5">
          <li
            v-for="(cause, idx) in task.diagnosis.rootCauses"
            :key="idx"
            class="flex items-start gap-2 text-[12.5px] leading-relaxed text-hx-t1"
          >
            <span class="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-hx-brand" />
            <span>{{ cause }}</span>
          </li>
        </ul>

        <!-- Clickable Code Evidence Chips -->
        <div v-if="task.diagnosis.evidences?.length" class="mt-3 space-y-2">
          <div class="text-[11.5px] font-medium text-hx-t3">源码定位证据（点击跳转代码行）</div>
          <div class="space-y-1.5">
            <button
              v-for="(ev, idx) in task.diagnosis.evidences"
              :key="idx"
              type="button"
              class="w-full rounded-lg border border-hx-border bg-hx-subtle/70 p-2.5 text-left transition-colors hover:border-hx-brand"
              @click="emit('inspect-evidence', ev.filePath, ev.startLine)"
            >
              <div class="flex items-center justify-between gap-2">
                <span class="flex items-center gap-1.5 font-mono text-[12px] font-medium text-hx-brand">
                  <HelixIcon name="file-java" :size="13" />
                  <span>{{ ev.filePath }}</span>
                </span>
                <span class="tabular-nums shrink-0 rounded bg-hx-surface px-1.5 py-0.5 font-mono text-[11px] text-hx-t2 border border-hx-border">
                  L{{ ev.startLine }}-L{{ ev.endLine }}
                </span>
              </div>
              <p class="mt-1 text-[12px] text-hx-t2">{{ ev.reason }}</p>
            </button>
          </div>
        </div>

        <!-- Git Blame Suspect Commits -->
        <div v-if="task.diagnosis.suspectCommits?.length" class="mt-3 space-y-1.5">
          <div class="text-[11.5px] font-medium text-hx-t3">Git Blame 疑似引入提交溯源</div>
          <div
            v-for="(sc, idx) in task.diagnosis.suspectCommits"
            :key="idx"
            class="rounded-lg border border-hx-border bg-hx-subtle/50 px-3 py-2 text-[12px]"
          >
            <div class="flex items-center gap-2">
              <HelixIcon name="commit" :size="13" class="text-hx-t3" />
              <span class="font-mono font-semibold text-hx-t1">{{ sc.commitHash?.slice(0, 8) }}</span>
              <span class="text-hx-t3">{{ sc.author }}</span>
              <span class="truncate text-hx-t2">{{ sc.message }}</span>
            </div>
            <p v-if="sc.relevance" class="mt-1 text-[11.5px] text-hx-t3">{{ sc.relevance }}</p>
          </div>
        </div>
      </section>

      <!-- Structured Fix Plan Card -->
      <section
        v-if="task?.fixPlan"
        class="rounded-xl border border-hx-border bg-hx-surface p-4"
      >
        <div class="flex items-center justify-between gap-2">
          <div class="flex items-center gap-2">
            <span class="flex h-6 w-6 items-center justify-center rounded-md bg-hx-brand-soft text-hx-brand">
              <HelixIcon name="spark" :size="14" />
            </span>
            <h3 class="text-[13.5px] font-semibold text-hx-t1">修复与测试方案 (Fix Plan)</h3>
          </div>
          <span class="rounded bg-hx-subtle px-2 py-0.5 text-[11px] text-hx-t2">
            {{ task.fixPlan.targetFiles?.length || 0 }} 个目标文件
          </span>
        </div>

        <p class="mt-2 text-[12.5px] leading-relaxed text-hx-t2">{{ task.fixPlan.summary }}</p>

        <div v-if="task.fixPlan.steps?.length" class="mt-3 space-y-1.5">
          <div
            v-for="step in task.fixPlan.steps"
            :key="step.order"
            class="flex items-start gap-2.5 rounded-lg border border-hx-border bg-hx-subtle/50 p-2.5 text-[12px]"
          >
            <span
              class="flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-hx-brand-soft font-mono text-[11px] font-semibold text-hx-brand"
            >
              {{ step.order }}
            </span>
            <div class="min-w-0 flex-1">
              <div class="flex flex-wrap items-center gap-1.5">
                <span class="rounded bg-hx-surface px-1.5 py-0.2 font-mono text-[10.5px] font-medium text-hx-t1 border border-hx-border">
                  {{ step.action }}
                </span>
                <button
                  type="button"
                  class="truncate font-mono text-[12px] font-medium text-hx-brand hover:underline"
                  @click="emit('inspect-evidence', step.targetFile, 1)"
                >
                  {{ step.targetFile }}
                </button>
              </div>
              <p class="mt-1 text-hx-t2">{{ step.description }}</p>
            </div>
          </div>
        </div>
      </section>

      <!-- Agent Execution Traces & Audited Tool Calls -->
      <section class="rounded-xl border border-hx-border bg-hx-surface p-4">
        <div class="mb-3 flex items-center justify-between">
          <div class="flex items-center gap-2">
            <span class="flex h-6 w-6 items-center justify-center rounded-md bg-hx-subtle text-hx-t2">
              <HelixIcon name="cpu" :size="14" />
            </span>
            <h3 class="text-[13.5px] font-semibold text-hx-t1">多 Agent 协作轨迹与工具审计</h3>
          </div>
          <div class="flex items-center gap-1 rounded-md bg-hx-subtle p-0.5 text-[11.5px]">
            <button
              type="button"
              class="rounded px-2 py-0.5 font-medium transition-colors"
              :class="
                traceSubTab === 'traces'
                  ? 'bg-hx-surface text-hx-brand shadow-sm'
                  : 'text-hx-t2 hover:text-hx-t1'
              "
              @click="traceSubTab = 'traces'"
            >
              Agent 调用 ({{ taskStore.traces.length }})
            </button>
            <button
              type="button"
              class="rounded px-2 py-0.5 font-medium transition-colors"
              :class="
                traceSubTab === 'tools'
                  ? 'bg-hx-surface text-hx-brand shadow-sm'
                  : 'text-hx-t2 hover:text-hx-t1'
              "
              @click="traceSubTab = 'tools'"
            >
              工具调用 ({{ taskStore.toolLogs.length }})
            </button>
          </div>
        </div>

        <!-- Traces List -->
        <div v-if="traceSubTab === 'traces'" class="space-y-2">
          <div v-if="taskStore.traces.length === 0" class="py-6 text-center text-[12.5px] text-hx-t3">
            暂无 Agent 执行轨迹，任务启动后将实时推送
          </div>
          <div
            v-for="tr in taskStore.traces"
            :key="tr.id"
            class="rounded-lg border border-hx-border bg-hx-subtle/45"
          >
            <button
              type="button"
              class="flex w-full items-center justify-between gap-2 px-3 py-2.5 text-left"
              @click="toggleTrace(tr.id)"
            >
              <div class="flex min-w-0 items-center gap-2">
                <HelixIcon
                  :name="expandedTraceIds.has(tr.id) ? 'chevron-down' : 'chevron-right'"
                  :size="13"
                  class="text-hx-t3"
                />
                <HelixIcon
                  :name="tr.success ? 'check-circle' : 'x-circle'"
                  :size="14"
                  :class="tr.success ? 'text-[var(--hx-success)]' : 'text-[var(--hx-danger)]'"
                />
                <span class="font-mono text-[11px] text-hx-t3">#{{ tr.stepOrder }}</span>
                <span class="truncate text-[12.5px] font-medium text-hx-t1">
                  {{ agentRoleLabel(tr.agentRole) }}
                </span>
                <span
                  v-if="tr.roundNo > 0"
                  class="rounded bg-hx-surface px-1.5 py-0.2 font-mono text-[10.5px] text-hx-t2 border border-hx-border"
                >
                  R{{ tr.roundNo }}
                </span>
              </div>

              <div class="flex shrink-0 items-center gap-2.5 tabular-nums text-[11px] text-hx-t3">
                <span class="hidden rounded bg-hx-surface px-1.5 py-0.2 font-mono text-[10.5px] sm:inline border border-hx-border">
                  {{ tr.modelName }}
                </span>
                <span>{{ formatTokens(tr.totalTokens) }} tok</span>
                <span>{{ formatDuration(tr.latencyMs) }}</span>
              </div>
            </button>

            <div
              v-if="expandedTraceIds.has(tr.id)"
              class="space-y-2 border-t border-hx-border px-3 py-2.5 text-[11.5px]"
            >
              <div class="flex flex-wrap gap-3 text-hx-t3 tabular-nums">
                <span>Prompt: {{ tr.promptTokens }}</span>
                <span>Completion: {{ tr.completionTokens }}</span>
                <span>时间: {{ formatShortTime(tr.createdAt) }}</span>
              </div>
              <div v-if="tr.errorMessage" class="rounded bg-[var(--hx-danger-soft)] p-2 text-[var(--hx-danger)]">
                {{ tr.errorMessage }}
              </div>
              <div v-if="tr.promptSummary">
                <div class="mb-1 font-medium text-hx-t3">输入摘要</div>
                <pre class="max-h-36 overflow-auto rounded border border-hx-border bg-hx-surface p-2 font-mono text-[11px] text-hx-t2 whitespace-pre-wrap">{{ tr.promptSummary }}</pre>
              </div>
              <div v-if="tr.outputJson">
                <div class="mb-1 font-medium text-hx-t3">结构化输出</div>
                <pre class="max-h-52 overflow-auto rounded border border-hx-border bg-hx-surface p-2 font-mono text-[11px] text-hx-t1 whitespace-pre-wrap">{{ prettyJson(tr.outputJson) }}</pre>
              </div>
            </div>
          </div>
        </div>

        <!-- Tool Logs List -->
        <div v-else class="space-y-2">
          <div v-if="taskStore.toolLogs.length === 0" class="py-6 text-center text-[12.5px] text-hx-t3">
            暂无受限工具调用记录
          </div>
          <div
            v-for="tool in taskStore.toolLogs"
            :key="tool.id"
            class="rounded-lg border border-hx-border bg-hx-subtle/45"
          >
            <button
              type="button"
              class="flex w-full items-center justify-between gap-2 px-3 py-2 text-left"
              @click="toggleTool(tool.id)"
            >
              <div class="flex min-w-0 items-center gap-2">
                <HelixIcon
                  :name="expandedToolIds.has(tool.id) ? 'chevron-down' : 'chevron-right'"
                  :size="13"
                  class="text-hx-t3"
                />
                <HelixIcon
                  :name="tool.success ? 'check-circle' : 'x-circle'"
                  :size="13"
                  :class="tool.success ? 'text-[var(--hx-success)]' : 'text-[var(--hx-danger)]'"
                />
                <span class="rounded bg-hx-brand-soft px-1.5 py-0.5 font-mono text-[11px] font-medium text-hx-brand">
                  {{ tool.toolName }}
                </span>
                <span class="truncate text-[11.5px] text-hx-t3">{{ tool.agentRole }}</span>
              </div>
              <span class="tabular-nums shrink-0 text-[11px] text-hx-t3">
                {{ tool.latencyMs }}ms
              </span>
            </button>

            <div
              v-if="expandedToolIds.has(tool.id)"
              class="space-y-2 border-t border-hx-border px-3 py-2 text-[11px]"
            >
              <div v-if="tool.argsJson">
                <div class="mb-1 text-hx-t3">调用参数</div>
                <pre class="max-h-32 overflow-auto rounded border border-hx-border bg-hx-surface p-2 font-mono text-hx-t2 whitespace-pre-wrap">{{ prettyJson(tool.argsJson) }}</pre>
              </div>
              <div v-if="tool.resultSummary">
                <div class="mb-1 text-hx-t3">返回摘要</div>
                <pre class="max-h-44 overflow-auto rounded border border-hx-border bg-hx-surface p-2 font-mono text-hx-t1 whitespace-pre-wrap">{{ tool.resultSummary }}</pre>
              </div>
            </div>
          </div>
        </div>
      </section>
    </div>

    <!-- Bottom Collapsible Real-Time Docker Sandbox Console -->
    <div class="shrink-0 border-t border-hx-border bg-[var(--hx-terminal-bg)] text-[var(--hx-terminal-text)]">
      <div class="flex h-9 items-center justify-between border-b border-white/10 px-3">
        <button
          type="button"
          class="flex items-center gap-2 text-[12px] font-medium text-white/85"
          @click="consoleOpen = !consoleOpen"
        >
          <HelixIcon :name="consoleOpen ? 'chevron-down' : 'chevron-right'" :size="13" />
          <HelixIcon name="terminal" :size="14" class="text-[#27D4D8]" />
          <span>Docker 无网沙箱终端日志 (Maven / JUnit)</span>
          <span class="tabular-nums rounded bg-white/10 px-1.5 py-0.2 font-mono text-[10.5px] text-white/70">
            {{ displayConsoleLines.length }} 行
          </span>
        </button>

        <div class="flex items-center gap-2">
          <button
            type="button"
            class="flex items-center gap-1 rounded px-2 py-0.5 text-[11px] text-white/70 transition-colors hover:bg-white/10 hover:text-white"
            @click="copyConsole"
          >
            <HelixIcon :name="copied ? 'check' : 'copy'" :size="12" />
            <span>{{ copied ? '已复制' : '复制日志' }}</span>
          </button>
        </div>
      </div>

      <div
        v-if="consoleOpen"
        ref="consoleScrollEl"
        class="h-[190px] overflow-y-auto px-3 py-2 font-mono text-[11.5px] leading-5"
      >
        <div v-if="displayConsoleLines.length === 0" class="py-6 text-center text-white/40">
          等待 Docker 无网沙箱执行编译与单元测试...
        </div>
        <div
          v-for="(line, i) in displayConsoleLines"
          :key="i"
          class="whitespace-pre-wrap break-all"
          :class="
            line.includes('[ERROR]') || line.includes('FAILURE')
              ? 'text-[#F76560]'
              : line.includes('BUILD SUCCESS') || line.includes('Tests run:')
                ? 'text-[#27C346]'
                : 'text-white/80'
          "
        >
          {{ line }}
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import { useTaskStore } from '@/stores/task';
import {
  agentRoleLabel,
  formatDuration,
  formatShortTime,
  formatTokens,
  isTerminalStatus,
  taskStatusLabel
} from '@/utils/format';
import HelixIcon from '@/components/icons/HelixIcon.vue';

const emit = defineEmits<{
  (e: 'inspect-evidence', filePath: string, startLine: number): void;
}>();

const taskStore = useTaskStore();
const task = computed(() => taskStore.currentTask);

const traceSubTab = ref<'traces' | 'tools'>('traces');
const expandedTraceIds = ref<Set<number>>(new Set());
const expandedToolIds = ref<Set<number>>(new Set());
const consoleOpen = ref(true);
const consoleScrollEl = ref<HTMLElement | null>(null);
const copied = ref(false);

const displayConsoleLines = computed(() => {
  if (taskStore.sandboxLogs.length > 0) {
    return taskStore.sandboxLogs;
  }
  const logTail = taskStore.latestSnapshot?.testReport?.logTail;
  if (logTail) {
    return logTail.split(/\r?\n/);
  }
  return [];
});

watch(
  () => displayConsoleLines.value.length,
  async () => {
    if (!consoleOpen.value) return;
    await nextTick();
    if (consoleScrollEl.value) {
      consoleScrollEl.value.scrollTop = consoleScrollEl.value.scrollHeight;
    }
  }
);

function toggleTrace(id: number) {
  const next = new Set(expandedTraceIds.value);
  if (next.has(id)) next.delete(id);
  else next.add(id);
  expandedTraceIds.value = next;
}

function toggleTool(id: number) {
  const next = new Set(expandedToolIds.value);
  if (next.has(id)) next.delete(id);
  else next.add(id);
  expandedToolIds.value = next;
}

function prettyJson(raw: string): string {
  try {
    return JSON.stringify(JSON.parse(raw), null, 2);
  } catch {
    return raw;
  }
}

async function copyConsole() {
  try {
    await navigator.clipboard.writeText(displayConsoleLines.value.join('\n'));
    copied.value = true;
    setTimeout(() => {
      copied.value = false;
    }, 1500);
  } catch {
    // Ignore clipboard failure
  }
}
</script>
