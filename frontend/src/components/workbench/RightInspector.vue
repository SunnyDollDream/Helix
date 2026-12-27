<template>
  <aside
    class="flex h-full w-[356px] shrink-0 flex-col border-l border-hx-border bg-hx-surface"
  >
    <div v-if="!task" class="flex flex-1 flex-col items-center justify-center px-6 text-center text-[12.5px] text-hx-t3">
      <HelixIcon name="workbench" :size="28" class="mb-2 text-hx-border-strong" />
      <span>选中维护任务后，在此查看状态机进度、演进风险审批、单测统计、审查与 PR 交付</span>
    </div>

    <div v-else class="flex-1 space-y-3 overflow-y-auto p-3.5">
      <!-- 1. 12-State Pipeline Stepper & Metadata Card -->
      <section class="rounded-xl border border-hx-border bg-hx-subtle/40 p-3.5">
        <div class="flex items-center justify-between gap-2">
          <span class="text-[12.5px] font-semibold text-hx-t1">状态机执行进度</span>
          <span
            class="rounded-full px-2 py-0.5 text-[11px] font-semibold"
            :class="statusClass(task.status)"
          >
            {{ taskStatusLabel(task.status) }}
          </span>
        </div>

        <!-- Compact 7-stage visual progress bar -->
        <div class="mt-3 grid grid-cols-7 gap-1">
          <div
            v-for="(st, idx) in pipelineStages"
            :key="st.key"
            class="flex flex-col items-center gap-1"
            :title="st.label"
          >
            <div
              class="h-1.5 w-full rounded-full transition-colors"
              :class="stageBarClass(idx)"
            />
            <span class="text-[10px] text-hx-t3">{{ st.short }}</span>
          </div>
        </div>

        <!-- Metadata Grid -->
        <div class="mt-3 grid grid-cols-2 gap-y-1.5 border-t border-hx-border pt-2.5 text-[11.5px]">
          <div class="text-hx-t3">发起人</div>
          <div class="text-right font-medium text-hx-t1">{{ task.createdByNickname }}</div>

          <div class="text-hx-t3">模型 / 轮次</div>
          <div class="tabular-nums text-right font-mono text-hx-t1">
            {{ task.modelPreset }} · R{{ task.currentRound }}/{{ task.maxRepairRounds }}
          </div>

          <div class="text-hx-t3">Token / 调用</div>
          <div class="tabular-nums text-right text-hx-t1">
            {{ formatTokens(task.totalTokens) }} · {{ task.llmCallCount }} 次
          </div>

          <div class="text-hx-t3">累计耗时</div>
          <div class="tabular-nums text-right text-hx-t1">{{ formatDuration(task.durationMs) }}</div>

          <template v-if="task.parentTaskId">
            <div class="text-hx-t3">关联源任务</div>
            <div class="text-right">
              <button
                type="button"
                class="font-mono text-hx-brand hover:underline"
                @click="emit('select-task', task.parentTaskId!)"
              >
                #{{ task.parentTaskId }}
              </button>
            </div>
          </template>

          <template v-if="task.issueNumber">
            <div class="text-hx-t3">关联 Issue</div>
            <div class="text-right font-mono text-hx-brand">
              <a
                v-if="task.issueUrl"
                :href="task.issueUrl"
                target="_blank"
                rel="noopener noreferrer"
                class="inline-flex items-center gap-1 hover:underline"
              >
                <span>#{{ task.issueNumber }}</span>
                <HelixIcon name="external-link" :size="11" />
              </a>
              <span v-else>#{{ task.issueNumber }}</span>
            </div>
          </template>
        </div>

        <div
          v-if="task.errorMessage"
          class="mt-2.5 rounded-lg border border-[var(--hx-danger)]/35 bg-[var(--hx-danger-soft)] p-2.5 text-[11.5px] leading-relaxed text-[var(--hx-danger)]"
        >
          {{ task.errorMessage }}
        </div>
      </section>

      <!-- 2. Evolution-Aware Risk Gate & HITL Approval Card -->
      <section
        v-if="task.riskLevel || task.status === 'WAITING_CONFIRMATION'"
        class="rounded-xl border p-3.5"
        :class="
          task.status === 'WAITING_CONFIRMATION'
            ? 'border-[var(--hx-warning)] bg-[var(--hx-warning-soft)]/60'
            : 'border-hx-border bg-hx-subtle/40'
        "
      >
        <div class="flex items-center justify-between gap-2">
          <div class="flex items-center gap-1.5">
            <HelixIcon
              name="shield"
              :size="15"
              :class="
                task.riskLevel === 'HIGH'
                  ? 'text-[var(--hx-danger)]'
                  : task.riskLevel === 'MEDIUM'
                    ? 'text-[var(--hx-warning)]'
                    : 'text-[var(--hx-success)]'
              "
            />
            <span class="text-[12.5px] font-semibold text-hx-t1">演进感知风险门禁</span>
          </div>
          <span class="rounded px-2 py-0.5 text-[11px] font-semibold" :class="riskBadgeClass(task.riskLevel)">
            {{ riskLevelLabel(task.riskLevel) }}
          </span>
        </div>

        <ul v-if="task.riskWarnings?.length" class="mt-2.5 space-y-1.5">
          <li
            v-for="(warn, i) in task.riskWarnings"
            :key="i"
            class="flex items-start gap-1.5 text-[11.5px] leading-relaxed text-hx-t2"
          >
            <HelixIcon name="alert" :size="12" class="mt-0.5 shrink-0 text-[var(--hx-warning)]" />
            <span>{{ warn }}</span>
          </li>
        </ul>

        <!-- Approval Attribution if already decided -->
        <div
          v-if="task.approvedByNickname"
          class="mt-2.5 rounded-md border border-hx-border bg-hx-surface px-2.5 py-2 text-[11.5px] text-hx-t2"
        >
          <div>
            审批人：<strong class="text-hx-t1">{{ task.approvedByNickname }}</strong>
            <span class="ml-1.5 text-hx-t3">{{ formatShortTime(task.approvedAt) }}</span>
          </div>
          <div v-if="task.approvalComment" class="mt-1 text-hx-t3">
            意见：{{ task.approvalComment }}
          </div>
        </div>

        <!-- Prominent HITL Approval Controls when WAITING_CONFIRMATION -->
        <div v-if="task.status === 'WAITING_CONFIRMATION'" class="mt-3 space-y-2 border-t border-[var(--hx-warning)]/30 pt-3">
          <div class="text-[12px] font-medium text-hx-t1">人工确认决策（审批通过后进入实施闭环）</div>
          <el-input
            v-model="approvalComment"
            type="textarea"
            :rows="2"
            placeholder="可选填写审批意见；打回重规划时建议说明调整方向"
          />
          <div v-if="canOperateTask" class="grid grid-cols-2 gap-2">
            <button
              type="button"
              :disabled="confirming"
              class="flex h-8 items-center justify-center gap-1 rounded-md bg-hx-brand text-[12px] font-medium text-white transition-colors hover:bg-hx-brand-hover disabled:opacity-60"
              @click="handleConfirm('APPROVE')"
            >
              <HelixIcon name="check" :size="13" />
              <span>批准并实施</span>
            </button>
            <button
              type="button"
              :disabled="confirming"
              class="flex h-8 items-center justify-center gap-1 rounded-md border border-[var(--hx-danger)]/50 bg-hx-surface text-[12px] font-medium text-[var(--hx-danger)] transition-colors hover:bg-[var(--hx-danger-soft)] disabled:opacity-60"
              @click="handleConfirm('REJECT')"
            >
              <HelixIcon name="x-circle" :size="13" />
              <span>打回重规划</span>
            </button>
          </div>
          <p v-else class="text-[11.5px] text-hx-t3">
            仅任务发起人（{{ task.createdByNickname }}）或管理员可执行审批操作。
          </p>
        </div>
      </section>

      <!-- 3. Sandbox Verification & JUnit Statistics Card -->
      <section v-if="latestSnap" class="rounded-xl border border-hx-border bg-hx-subtle/40 p-3.5">
        <div class="flex items-center justify-between gap-2">
          <div class="flex items-center gap-1.5">
            <HelixIcon name="terminal" :size="14" class="text-hx-brand" />
            <span class="text-[12.5px] font-semibold text-hx-t1">
              沙箱单测统计 (第 {{ latestSnap.roundNo }} 轮)
            </span>
          </div>
          <span
            class="rounded px-1.5 py-0.5 text-[10.5px] font-semibold"
            :class="
              latestSnap.compilePassed && latestSnap.testsFailed === 0
                ? 'bg-[var(--hx-success-soft)] text-[var(--hx-success)]'
                : 'bg-[var(--hx-danger-soft)] text-[var(--hx-danger)]'
            "
          >
            {{ latestSnap.compilePassed ? (latestSnap.testsFailed === 0 ? '全部通过' : '存在失败') : '编译失败' }}
          </span>
        </div>

        <div class="mt-2.5 grid grid-cols-3 gap-2 text-center tabular-nums">
          <div class="rounded-lg border border-hx-border bg-hx-surface py-2">
            <div class="text-[15px] font-semibold text-hx-t1">{{ latestSnap.testsRun }}</div>
            <div class="text-[10.5px] text-hx-t3">运行用例</div>
          </div>
          <div class="rounded-lg border border-hx-border bg-hx-surface py-2">
            <div class="text-[15px] font-semibold text-[var(--hx-success)]">{{ latestSnap.testsPassed }}</div>
            <div class="text-[10.5px] text-hx-t3">通过</div>
          </div>
          <div class="rounded-lg border border-hx-border bg-hx-surface py-2">
            <div class="text-[15px] font-semibold text-[var(--hx-danger)]">{{ latestSnap.testsFailed }}</div>
            <div class="text-[10.5px] text-hx-t3">失败</div>
          </div>
        </div>

        <div v-if="latestSnap.testReport?.failures?.length" class="mt-2.5 space-y-1.5">
          <div
            v-for="(fail, idx) in latestSnap.testReport.failures"
            :key="idx"
            class="rounded-md border border-[var(--hx-danger)]/30 bg-[var(--hx-danger-soft)]/70 p-2 text-[11px]"
          >
            <div class="font-mono font-semibold text-[var(--hx-danger)]">
              {{ fail.testClass }}#{{ fail.testMethod }}
            </div>
            <div class="mt-0.5 text-hx-t1">{{ fail.message }}</div>
          </div>
        </div>
      </section>

      <!-- 4. Independent Code Review Report Card -->
      <section v-if="task.review" class="rounded-xl border border-hx-border bg-hx-subtle/40 p-3.5">
        <div class="flex items-center justify-between gap-2">
          <span class="text-[12.5px] font-semibold text-hx-t1">独立代码审查报告</span>
          <span
            class="rounded px-2 py-0.5 text-[10.5px] font-semibold"
            :class="
              task.review.overallRating === 'APPROVE'
                ? 'bg-[var(--hx-success-soft)] text-[var(--hx-success)]'
                : task.review.overallRating === 'REQUEST_CHANGES'
                  ? 'bg-[var(--hx-danger-soft)] text-[var(--hx-danger)]'
                  : 'bg-[var(--hx-warning-soft)] text-[var(--hx-warning)]'
            "
          >
            {{ task.review.overallRating }}
          </span>
        </div>
        <p class="mt-2 text-[12px] leading-relaxed text-hx-t2">{{ task.review.summary }}</p>

        <div v-if="task.review.cochangeOmissionWarnings?.length" class="mt-2 space-y-1">
          <div class="text-[11px] font-medium text-[var(--hx-warning)]">共变遗漏核查提醒</div>
          <div
            v-for="(w, i) in task.review.cochangeOmissionWarnings"
            :key="i"
            class="rounded bg-[var(--hx-warning-soft)] px-2 py-1 text-[11px] text-hx-t1"
          >
            {{ w }}
          </div>
        </div>
        <div v-if="task.review.testCoverageAssessment" class="mt-2 text-[11.5px] text-hx-t3">
          测试覆盖度：{{ task.review.testCoverageAssessment }}
        </div>
      </section>

      <!-- 5. Git Delivery & Conflict Resolution Zone -->
      <section
        v-if="showDeliverySection"
        class="rounded-xl border border-hx-border bg-hx-subtle/40 p-3.5"
      >
        <div class="mb-2.5 flex items-center justify-between">
          <div class="flex items-center gap-1.5">
            <HelixIcon name="git-pr" :size="14" class="text-hx-brand" />
            <span class="text-[12.5px] font-semibold text-hx-t1">补丁交付与 Pull Request</span>
          </div>
          <span class="font-mono text-[10.5px] text-hx-t3">{{ task.baseBranch }}</span>
        </div>

        <!-- Delivered PR Link Banner -->
        <div
          v-if="task.prUrl"
          class="mb-2.5 flex items-center justify-between rounded-lg border border-[var(--hx-success)]/35 bg-[var(--hx-success-soft)] px-3 py-2 text-[12px]"
        >
          <span class="font-medium text-[var(--hx-success)]">
            PR {{ task.prNumber ? `#${task.prNumber}` : '' }} 已创建
          </span>
          <a
            :href="task.prUrl"
            target="_blank"
            rel="noopener noreferrer"
            class="inline-flex items-center gap-1 font-medium text-hx-brand hover:underline"
          >
            <span>打开 PR</span>
            <HelixIcon name="external-link" :size="12" />
          </a>
        </div>

        <div v-if="canOperateTask" class="space-y-2">
          <!-- Primary: Push & Create PR -->
          <button
            type="button"
            class="flex h-9 w-full items-center justify-center gap-1.5 rounded-md bg-hx-brand text-[12.5px] font-medium text-white transition-colors hover:bg-hx-brand-hover"
            @click="openPrDialog"
          >
            <HelixIcon name="git-pr" :size="14" />
            <span>一键推送分支并创建 PR</span>
          </button>

          <!-- Baseline Merge Pre-check -->
          <button
            type="button"
            :disabled="checkingMerge"
            class="flex h-8 w-full items-center justify-center gap-1.5 rounded-md border border-hx-border bg-hx-surface text-[12px] font-medium text-hx-t1 transition-colors hover:border-hx-brand hover:text-hx-brand disabled:opacity-50"
            @click="handleCheckMerge"
          >
            <HelixIcon :name="checkingMerge ? 'spinner' : 'git-merge'" :size="13" :spin="checkingMerge" />
            <span>推送前基线合并预检 (Merge-and-Reverify)</span>
          </button>

          <div
            v-if="mergeCheckMessage"
            class="rounded-md border border-hx-border bg-hx-surface px-2.5 py-2 text-[11.5px] text-hx-t2"
          >
            {{ mergeCheckMessage }}
          </div>
        </div>

        <!-- Collapsible Fallback Offline Delivery -->
        <div class="mt-3 border-t border-hx-border pt-2.5">
          <button
            type="button"
            class="flex w-full items-center justify-between text-[11.5px] font-medium text-hx-t3 hover:text-hx-t1"
            @click="fallbackOpen = !fallbackOpen"
          >
            <span>离线 / 兜底交付通道</span>
            <HelixIcon :name="fallbackOpen ? 'chevron-down' : 'chevron-right'" :size="12" />
          </button>

          <div v-if="fallbackOpen" class="mt-2 grid grid-cols-2 gap-2">
            <button
              type="button"
              :disabled="exportingPatch || !canOperateTask"
              class="flex h-8 items-center justify-center gap-1 rounded-md border border-hx-border bg-hx-surface text-[11.5px] font-medium text-hx-t2 transition-colors hover:border-hx-brand hover:text-hx-brand disabled:opacity-50"
              @click="handleExportPatch"
            >
              <HelixIcon name="download" :size="12" />
              <span>下载 .patch</span>
            </button>
            <button
              type="button"
              class="flex h-8 items-center justify-center gap-1 rounded-md border border-hx-border bg-hx-surface text-[11.5px] font-medium text-hx-t2 transition-colors hover:border-hx-brand hover:text-hx-brand"
              @click="openPrMarkdownPreview"
            >
              <HelixIcon name="copy" :size="12" />
              <span>PR Markdown</span>
            </button>
          </div>
        </div>
      </section>

      <!-- 6. Team Review Comments Card -->
      <section class="rounded-xl border border-hx-border bg-hx-subtle/40 p-3.5">
        <div class="mb-2.5 flex items-center justify-between">
          <div class="flex items-center gap-1.5">
            <HelixIcon name="comment" :size="14" class="text-hx-t2" />
            <span class="text-[12.5px] font-semibold text-hx-t1">团队评审留言</span>
          </div>
          <span class="tabular-nums text-[11px] text-hx-t3">{{ taskStore.comments.length }} 条</span>
        </div>

        <div v-if="taskStore.comments.length > 0" class="mb-3 max-h-48 space-y-2 overflow-y-auto">
          <div
            v-for="c in taskStore.comments"
            :key="c.id"
            class="rounded-lg border border-hx-border bg-hx-surface p-2.5"
          >
            <div class="flex items-center justify-between text-[11px]">
              <span class="font-medium text-hx-t1">{{ c.nickname }}</span>
              <span class="tabular-nums text-hx-t3">{{ formatShortTime(c.createdAt) }}</span>
            </div>
            <p class="mt-1 whitespace-pre-wrap text-[12px] leading-relaxed text-hx-t2">{{ c.content }}</p>
          </div>
        </div>

        <div class="flex gap-1.5">
          <input
            v-model="commentInput"
            type="text"
            placeholder="对 Diff 或测试结果发表评审留言..."
            class="h-8 min-w-0 flex-1 rounded-md border border-hx-border bg-hx-surface px-2.5 text-[12px] text-hx-t1 outline-none placeholder:text-hx-t3 focus:border-hx-brand"
            @keyup.enter="submitComment"
          />
          <button
            type="button"
            :disabled="!commentInput.trim() || sendingComment"
            class="flex h-8 w-8 shrink-0 items-center justify-center rounded-md bg-hx-brand text-white transition-colors hover:bg-hx-brand-hover disabled:opacity-50"
            title="发送留言"
            @click="submitComment"
          >
            <HelixIcon name="send" :size="13" />
          </button>
        </div>
      </section>
    </div>

    <!-- Push & Create PR Dialog -->
    <el-dialog v-model="prDialogVisible" title="推送隔离分支并创建 Pull Request" width="520px">
      <div class="space-y-3">
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">Pull Request 标题</label>
          <el-input v-model="prForm.title" placeholder="自动按任务与 Issue 生成" />
        </div>
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">Git 提交说明 (Conventional Commits)</label>
          <el-input v-model="prForm.commitMessage" placeholder="fix: ..." />
        </div>
        <div class="flex items-center justify-between rounded-lg border border-hx-border bg-hx-subtle px-3 py-2">
          <span class="text-[12.5px] text-hx-t1">创建为 Draft PR（草稿）</span>
          <el-switch v-model="prForm.draft" />
        </div>
      </div>
      <template #footer>
        <el-button @click="prDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="creatingPr" @click="submitCreatePr">
          确认推送并创建
        </el-button>
      </template>
    </el-dialog>

    <!-- PR Markdown Preview & Copy Dialog -->
    <el-dialog v-model="mdDialogVisible" title="标准 PR Markdown 描述" width="660px">
      <div v-if="prMarkdownData" class="space-y-3">
        <div class="flex items-center justify-between rounded-lg border border-hx-border bg-hx-subtle px-3 py-2 text-[12px]">
          <span class="truncate font-mono text-hx-t1">{{ prMarkdownData.suggestedTitle }}</span>
          <button
            type="button"
            class="flex shrink-0 items-center gap-1 rounded bg-hx-brand px-2.5 py-1 text-[11.5px] font-medium text-white hover:bg-hx-brand-hover"
            @click="copyPrMarkdown"
          >
            <HelixIcon :name="copiedMd ? 'check' : 'copy'" :size="12" />
            <span>{{ copiedMd ? '已复制' : '一键复制全文' }}</span>
          </button>
        </div>
        <div
          class="hx-markdown max-h-[420px] overflow-y-auto rounded-lg border border-hx-border bg-hx-surface p-4"
          v-html="renderedPrMarkdown"
        />
      </div>
    </el-dialog>

    <!-- C0410 Multi-Branch Merge Conflict Dialog -->
    <MergeConflictDialog
      v-model="conflictDialogVisible"
      :conflict="conflictData"
      @resolved-task-created="(childId) => emit('select-task', childId)"
    />
  </aside>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue';
import MarkdownIt from 'markdown-it';
import { ElMessage } from 'element-plus';
import { ApiError } from '@/api/client';
import { useAuthStore } from '@/stores/auth';
import { useTaskStore } from '@/stores/task';
import {
  formatDuration,
  formatShortTime,
  formatTokens,
  riskLevelLabel,
  taskStatusLabel,
  taskStatusTone
} from '@/utils/format';
import type { ConflictErrorData, PrMarkdownResult } from '@/types/api';
import HelixIcon from '@/components/icons/HelixIcon.vue';
import MergeConflictDialog from './MergeConflictDialog.vue';

const emit = defineEmits<{
  (e: 'select-task', taskId: number): void;
}>();

const md = new MarkdownIt({ html: false, linkify: true, breaks: true });

const authStore = useAuthStore();
const taskStore = useTaskStore();

const task = computed(() => taskStore.currentTask);
const latestSnap = computed(() => taskStore.latestSnapshot);

const canOperateTask = computed(() => {
  if (!task.value || !authStore.user) return false;
  return authStore.isAdmin || authStore.user.id === task.value.createdBy;
});

const showDeliverySection = computed(() => {
  if (!task.value) return false;
  return (
    task.value.status === 'COMPLETED' ||
    task.value.status === 'NEED_HUMAN_REVIEW' ||
    taskStore.changedFiles.length > 0
  );
});

const pipelineStages = [
  { key: 'CREATED', short: '创建', label: '任务创建与隔离工作区' },
  { key: 'ANALYZING', short: '诊断', label: '诊断分析 Agent' },
  { key: 'PLANNING', short: '规划', label: '方案规划 Agent' },
  { key: 'WAITING_CONFIRMATION', short: '门禁', label: '演进风险门禁' },
  { key: 'IMPLEMENTING', short: '编码', label: '实现与修复 Agent' },
  { key: 'TESTING', short: '单测', label: 'Docker 沙箱单测' },
  { key: 'COMPLETED', short: '审查', label: '代码审查与完成' }
];

function currentStageIndex(status: string): number {
  const map: Record<string, number> = {
    CREATED: 0,
    ANALYZING: 1,
    PLANNING: 2,
    WAITING_CONFIRMATION: 3,
    IMPLEMENTING: 4,
    TESTING: 5,
    REPAIRING: 4,
    REVIEWING: 6,
    COMPLETED: 7,
    NEED_HUMAN_REVIEW: 6,
    FAILED: 6,
    CANCELLED: 0
  };
  return map[status] ?? 0;
}

function stageBarClass(idx: number): string {
  const st = task.value?.status || '';
  const cur = currentStageIndex(st);
  if (st === 'COMPLETED') return 'bg-[var(--hx-success)]';
  if (idx < cur) return 'bg-hx-brand';
  if (idx === cur) {
    if (st === 'WAITING_CONFIRMATION' || st === 'REPAIRING' || st === 'NEED_HUMAN_REVIEW') {
      return 'bg-[var(--hx-warning)]';
    }
    if (st === 'FAILED') return 'bg-[var(--hx-danger)]';
    return 'bg-hx-brand animate-pulse';
  }
  return 'bg-hx-hover';
}

function statusClass(status: string): string {
  const tone = taskStatusTone(status);
  if (tone === 'success') return 'bg-[var(--hx-success-soft)] text-[var(--hx-success)]';
  if (tone === 'warning') return 'bg-[var(--hx-warning-soft)] text-[var(--hx-warning)]';
  if (tone === 'danger') return 'bg-[var(--hx-danger-soft)] text-[var(--hx-danger)]';
  if (tone === 'neutral') return 'bg-hx-subtle text-hx-t3';
  return 'bg-hx-brand-soft text-hx-brand';
}

function riskBadgeClass(level: string | null): string {
  if (level === 'HIGH') return 'bg-[var(--hx-danger-soft)] text-[var(--hx-danger)]';
  if (level === 'MEDIUM') return 'bg-[var(--hx-warning-soft)] text-[var(--hx-warning)]';
  return 'bg-[var(--hx-success-soft)] text-[var(--hx-success)]';
}

// Approval
const approvalComment = ref('');
const confirming = ref(false);

async function handleConfirm(action: 'APPROVE' | 'REJECT') {
  if (!task.value) return;
  confirming.value = true;
  try {
    await taskStore.confirmTask(task.value.id, action, approvalComment.value.trim());
    approvalComment.value = '';
    ElMessage.success(action === 'APPROVE' ? '已批准方案，任务恢复执行' : '已附意见打回重新规划');
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '审批操作失败');
  } finally {
    confirming.value = false;
  }
}

// Delivery & Merge Conflict
const checkingMerge = ref(false);
const mergeCheckMessage = ref('');
const conflictDialogVisible = ref(false);
const conflictData = ref<ConflictErrorData | null>(null);
const fallbackOpen = ref(true);
const exportingPatch = ref(false);

const prDialogVisible = ref(false);
const creatingPr = ref(false);
const prForm = reactive({
  title: '',
  commitMessage: '',
  draft: false
});

const mdDialogVisible = ref(false);
const prMarkdownData = ref<PrMarkdownResult | null>(null);
const copiedMd = ref(false);

const renderedPrMarkdown = computed(() =>
  prMarkdownData.value ? md.render(prMarkdownData.value.markdownBody) : ''
);

async function handleCheckMerge() {
  if (!task.value) return;
  checkingMerge.value = true;
  mergeCheckMessage.value = '';
  try {
    const res = await taskStore.checkMerge(task.value.id);
    mergeCheckMessage.value = res.message;
    if (res.status === 'MERGED_TEST_FAILED') {
      ElMessage.warning(res.message);
    } else {
      ElMessage.success(res.message);
    }
  } catch (err: unknown) {
    if (err instanceof ApiError && err.code === 'C0410' && err.data) {
      conflictData.value = err.data as ConflictErrorData;
      conflictDialogVisible.value = true;
    } else {
      ElMessage.error(err instanceof Error ? err.message : '合并预检失败');
    }
  } finally {
    checkingMerge.value = false;
  }
}

async function openPrDialog() {
  if (!task.value) return;
  prForm.draft = false;
  try {
    const preview = await taskStore.getPrMarkdown(task.value.id);
    prForm.title = preview.suggestedTitle;
    prForm.commitMessage = preview.suggestedCommitMessage;
  } catch {
    prForm.title = task.value.title;
    prForm.commitMessage = '';
  }
  prDialogVisible.value = true;
}

async function submitCreatePr() {
  if (!task.value) return;
  creatingPr.value = true;
  try {
    const res = await taskStore.createPr(task.value.id, {
      draft: prForm.draft,
      title: prForm.title.trim() || undefined,
      commitMessage: prForm.commitMessage.trim() || undefined
    });
    prDialogVisible.value = false;
    ElMessage.success(`PR ${res.prNumber ? `#${res.prNumber} ` : ''}创建成功`);
  } catch (err: unknown) {
    if (err instanceof ApiError && err.code === 'C0410' && err.data) {
      prDialogVisible.value = false;
      conflictData.value = err.data as ConflictErrorData;
      conflictDialogVisible.value = true;
    } else {
      ElMessage.error(err instanceof Error ? err.message : '创建 PR 失败，可使用下方离线兜底通道');
    }
  } finally {
    creatingPr.value = false;
  }
}

async function handleExportPatch() {
  if (!task.value) return;
  exportingPatch.value = true;
  try {
    const filename = await taskStore.exportPatch(task.value.id);
    ElMessage.success(`已导出补丁文件 ${filename}`);
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '导出补丁失败');
  } finally {
    exportingPatch.value = false;
  }
}

async function openPrMarkdownPreview() {
  if (!task.value) return;
  try {
    prMarkdownData.value = await taskStore.getPrMarkdown(task.value.id);
    copiedMd.value = false;
    mdDialogVisible.value = true;
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '获取 PR Markdown 失败');
  }
}

async function copyPrMarkdown() {
  if (!prMarkdownData.value) return;
  try {
    await navigator.clipboard.writeText(prMarkdownData.value.markdownBody);
    copiedMd.value = true;
    ElMessage.success('PR Markdown 已复制到剪贴板');
  } catch {
    ElMessage.error('复制失败，请手动选中复制');
  }
}

// Comments
const commentInput = ref('');
const sendingComment = ref(false);

async function submitComment() {
  if (!task.value || !commentInput.value.trim()) return;
  sendingComment.value = true;
  try {
    await taskStore.addComment(task.value.id, commentInput.value.trim());
    commentInput.value = '';
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '发送留言失败');
  } finally {
    sendingComment.value = false;
  }
}
</script>
