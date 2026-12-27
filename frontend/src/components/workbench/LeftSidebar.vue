<template>
  <aside
    class="flex h-full w-[308px] shrink-0 flex-col border-r border-hx-border bg-hx-surface select-none"
  >
    <!-- 4-Segment ByteDance Pill Switcher -->
    <div class="border-b border-hx-border p-2.5">
      <div class="grid grid-cols-4 gap-1 rounded-lg bg-hx-subtle p-1">
        <button
          v-for="tab in tabs"
          :key="tab.key"
          type="button"
          class="flex items-center justify-center gap-1 rounded-md py-1.5 text-[12px] font-medium transition-colors"
          :class="
            activeTab === tab.key
              ? 'bg-hx-surface text-hx-brand shadow-sm'
              : 'text-hx-t2 hover:text-hx-t1'
          "
          @click="activeTab = tab.key"
        >
          <span>{{ tab.label }}</span>
          <span
            v-if="tab.count > 0"
            class="tabular-nums rounded-full px-1 text-[10px]"
            :class="
              activeTab === tab.key
                ? 'bg-hx-brand-soft text-hx-brand'
                : 'bg-hx-hover text-hx-t3'
            "
          >
            {{ tab.count }}
          </span>
        </button>
      </div>
    </div>

    <!-- TAB 1: ISSUES -->
    <div v-if="activeTab === 'issues'" class="flex min-h-0 flex-1 flex-col">
      <div class="flex items-center justify-between gap-2 border-b border-hx-border px-3 py-2">
        <div class="flex items-center gap-1">
          <button
            v-for="st in (['open', 'closed', 'all'] as const)"
            :key="st"
            type="button"
            class="rounded px-2 py-0.5 text-[11px] font-medium transition-colors"
            :class="
              repoStore.issueStateFilter === st
                ? 'bg-hx-brand-soft text-hx-brand'
                : 'text-hx-t3 hover:bg-hx-subtle hover:text-hx-t1'
            "
            @click="changeIssueState(st)"
          >
            {{ st === 'open' ? 'Open' : st === 'closed' ? 'Closed' : '全部' }}
          </button>
        </div>

        <button
          type="button"
          :disabled="!repoStore.currentRepoId || repoStore.syncingIssues"
          class="flex items-center gap-1 rounded-md border border-hx-border px-2 py-1 text-[11px] font-medium text-hx-t2 transition-colors hover:border-hx-brand hover:text-hx-brand disabled:opacity-50"
          @click="handleSyncIssues"
        >
          <HelixIcon name="sync" :size="12" :spin="repoStore.syncingIssues" />
          <span>同步</span>
        </button>
      </div>

      <div class="flex-1 space-y-2 overflow-y-auto p-2.5">
        <div v-if="!repoStore.currentRepoId" class="py-10 text-center text-[12.5px] text-hx-t3">
          请先在顶部选择或导入代码仓库
        </div>
        <div
          v-else-if="repoStore.loadingIssues"
          class="flex items-center justify-center gap-2 py-10 text-[12.5px] text-hx-t3"
        >
          <HelixIcon name="spinner" :size="15" spin />
          <span>加载 Issue 中...</span>
        </div>
        <div
          v-else-if="repoStore.issues.length === 0"
          class="py-10 text-center text-[12.5px] text-hx-t3"
        >
          当前状态下暂无 Issue，可点击右上角“同步”拉取
        </div>

        <div
          v-for="issue in repoStore.issues"
          :key="issue.id"
          class="rounded-lg border border-hx-border bg-hx-surface p-3 transition-colors hover:border-hx-border-strong"
        >
          <div class="flex items-start justify-between gap-2">
            <button
              type="button"
              class="min-w-0 flex-1 text-left"
              @click="toggleIssueExpand(issue.id)"
            >
              <div class="flex items-center gap-1.5">
                <span class="tabular-nums font-mono text-[11px] font-semibold text-hx-brand">
                  #{{ issue.issueNumber }}
                </span>
                <span
                  class="rounded px-1.5 py-0.2 text-[10px] font-medium"
                  :class="
                    issue.state === 'open'
                      ? 'bg-[var(--hx-success-soft)] text-[var(--hx-success)]'
                      : 'bg-hx-subtle text-hx-t3'
                  "
                >
                  {{ issue.state }}
                </span>
                <span v-if="issue.commentCount > 0" class="flex items-center gap-0.5 text-[10.5px] text-hx-t3">
                  <HelixIcon name="comment" :size="11" />
                  <span>{{ issue.commentCount }}</span>
                </span>
              </div>
              <div class="mt-1 line-clamp-2 text-[13px] font-medium leading-snug text-hx-t1">
                {{ issue.title }}
              </div>
            </button>
          </div>

          <!-- Labels -->
          <div v-if="issue.labels?.length" class="mt-2 flex flex-wrap gap-1">
            <span
              v-for="lb in issue.labels"
              :key="lb"
              class="rounded bg-hx-subtle px-1.5 py-0.5 text-[10.5px] text-hx-t2"
            >
              {{ lb }}
            </span>
          </div>

          <!-- Expandable Body -->
          <div
            v-if="expandedIssueIds.has(issue.id)"
            class="mt-2 rounded-md border border-hx-border bg-hx-subtle/70 p-2 text-[12px] leading-relaxed text-hx-t2 whitespace-pre-wrap break-words"
          >
            {{ issue.body || '暂无正文描述' }}
          </div>

          <!-- Collaborator Anti-Collision Status Badge -->
          <div v-if="issue.activeTask" class="mt-2.5">
            <button
              type="button"
              class="flex w-full items-center justify-between rounded-md border border-[var(--hx-warning)]/40 bg-[var(--hx-warning-soft)] px-2.5 py-1.5 text-[11.5px] font-medium text-[var(--hx-warning)] transition-opacity hover:opacity-90"
              @click="emit('select-task', issue.activeTask.taskId)"
            >
              <span class="flex items-center gap-1.5 truncate">
                <span class="h-1.5 w-1.5 rounded-full bg-[var(--hx-warning)] animate-pulse" />
                <span>{{ taskStatusLabel(issue.activeTask.status) }} · {{ issue.activeTask.ownerNickname }}</span>
              </span>
              <span class="shrink-0 font-mono text-[11px]">#{{ issue.activeTask.taskId }}</span>
            </button>
          </div>
          <div v-else-if="issue.latestTask" class="mt-2.5">
            <button
              type="button"
              class="flex w-full items-center justify-between rounded-md border border-hx-border bg-hx-subtle px-2.5 py-1 text-[11px] text-hx-t2 transition-colors hover:border-hx-brand hover:text-hx-brand"
              @click="emit('select-task', issue.latestTask.taskId)"
            >
              <span class="truncate">
                最近：{{ taskStatusLabel(issue.latestTask.status) }} · {{ issue.latestTask.ownerNickname }}
              </span>
              <span class="shrink-0 font-mono">#{{ issue.latestTask.taskId }}</span>
            </button>
          </div>

          <!-- 1-Click Actions -->
          <div class="mt-2.5 flex items-center gap-1.5">
            <button
              type="button"
              :disabled="runningIssueNo === issue.issueNumber"
              class="flex flex-1 items-center justify-center gap-1 rounded-md bg-hx-brand px-2.5 py-1.5 text-[12px] font-medium text-white transition-colors hover:bg-hx-brand-hover disabled:opacity-60"
              @click="triggerIssueRun(issue, 'AUTO_REPAIR', false)"
            >
              <HelixIcon
                :name="runningIssueNo === issue.issueNumber ? 'spinner' : 'play'"
                :size="12"
                :spin="runningIssueNo === issue.issueNumber"
              />
              <span>一键修复</span>
            </button>
            <button
              type="button"
              :disabled="runningIssueNo === issue.issueNumber"
              class="flex items-center justify-center gap-1 rounded-md border border-hx-border bg-hx-surface px-2.5 py-1.5 text-[12px] font-medium text-hx-t2 transition-colors hover:border-hx-brand hover:text-hx-brand disabled:opacity-60"
              @click="triggerIssueRun(issue, 'DIAGNOSE_ONLY', false)"
            >
              <HelixIcon name="target" :size="12" />
              <span>仅定位</span>
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- TAB 2: TASKS -->
    <div v-else-if="activeTab === 'tasks'" class="flex min-h-0 flex-1 flex-col">
      <div class="space-y-2 border-b border-hx-border p-2.5">
        <button
          type="button"
          :disabled="!repoStore.currentRepoId"
          class="flex h-8 w-full items-center justify-center gap-1.5 rounded-md bg-hx-brand text-[12.5px] font-medium text-white transition-colors hover:bg-hx-brand-hover disabled:opacity-50"
          @click="createTaskVisible = true"
        >
          <HelixIcon name="plus" :size="14" />
          <span>手动发起维护任务</span>
        </button>

        <div class="grid grid-cols-2 gap-1.5">
          <el-select
            v-model="taskStore.filterCreatorId"
            placeholder="全部成员"
            clearable
            size="small"
            @change="reloadTasks"
          >
            <el-option
              v-if="authStore.user"
              label="仅看我发起的"
              :value="authStore.user.id"
            />
            <el-option
              v-for="m in otherMembers"
              :key="m.userId"
              :label="m.nickname"
              :value="m.userId"
            />
          </el-select>

          <el-select
            v-model="taskStore.filterStatus"
            placeholder="全部状态"
            clearable
            size="small"
            @change="reloadTasks"
          >
            <el-option label="待人工审批" value="WAITING_CONFIRMATION" />
            <el-option label="已完成" value="COMPLETED" />
            <el-option label="待人工介入" value="NEED_HUMAN_REVIEW" />
            <el-option label="执行失败" value="FAILED" />
            <el-option label="已取消" value="CANCELLED" />
          </el-select>
        </div>
      </div>

      <div class="flex-1 space-y-2 overflow-y-auto p-2.5">
        <div
          v-if="taskStore.tasks.length === 0"
          class="py-10 text-center text-[12.5px] text-hx-t3"
        >
          暂无维护任务，可从 Issue 一键发起或手动新建
        </div>

        <button
          v-for="t in taskStore.tasks"
          :key="t.id"
          type="button"
          class="w-full rounded-lg border p-3 text-left transition-colors"
          :class="
            taskStore.currentTaskId === t.id
              ? 'border-hx-brand bg-hx-brand-soft/45'
              : 'border-hx-border bg-hx-surface hover:border-hx-border-strong'
          "
          @click="emit('select-task', t.id)"
        >
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-1.5">
              <span class="tabular-nums font-mono text-[11px] font-semibold text-hx-t2">
                #{{ t.id }}
              </span>
              <span
                class="rounded px-1.5 py-0.2 text-[10px] font-medium"
                :class="
                  t.taskType === 'CONFLICT_RESOLVE'
                    ? 'bg-[var(--hx-warning-soft)] text-[var(--hx-warning)]'
                    : 'bg-hx-subtle text-hx-t2'
                "
              >
                {{ taskTypeLabel(t.taskType) }}
              </span>
              <span
                v-if="t.parentTaskId"
                class="font-mono text-[10px] text-hx-t3"
              >
                &larr; #{{ t.parentTaskId }}
              </span>
            </div>

            <span
              class="rounded-full px-2 py-0.5 text-[10.5px] font-medium"
              :class="statusBadgeClass(t.status)"
            >
              {{ taskStatusLabel(t.status) }}
            </span>
          </div>

          <div class="mt-1.5 line-clamp-2 text-[12.5px] font-medium leading-snug text-hx-t1">
            {{ t.title }}
          </div>

          <div class="mt-2 flex items-center justify-between text-[11px] text-hx-t3">
            <div class="flex items-center gap-1.5">
              <span
                class="flex h-4 w-4 items-center justify-center rounded-full bg-hx-subtle text-[9.5px] font-semibold text-hx-t1 border border-hx-border"
              >
                {{ (t.createdByNickname || 'U').slice(0, 1).toUpperCase() }}
              </span>
              <span class="max-w-[85px] truncate">{{ t.createdByNickname }}</span>
            </div>
            <div class="flex items-center gap-2 tabular-nums">
              <span>{{ formatTokens(t.totalTokens) }} tok</span>
              <span>{{ formatDuration(t.durationMs) }}</span>
            </div>
          </div>
        </button>
      </div>
    </div>

    <!-- TAB 3: FILE TREE -->
    <div v-else-if="activeTab === 'files'" class="flex min-h-0 flex-1 flex-col">
      <div class="border-b border-hx-border p-2.5">
        <div class="relative">
          <HelixIcon
            name="search"
            :size="13"
            class="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-hx-t3"
          />
          <input
            v-model="fileSearch"
            type="text"
            placeholder="过滤文件名或路径..."
            class="h-8 w-full rounded-md border border-hx-border bg-hx-subtle pl-8 pr-3 text-[12px] text-hx-t1 outline-none placeholder:text-hx-t3 focus:border-hx-brand focus:bg-hx-surface"
          />
        </div>
      </div>

      <div class="flex-1 overflow-y-auto p-2">
        <div v-if="filteredTree.length === 0" class="py-10 text-center text-[12.5px] text-hx-t3">
          暂无匹配文件
        </div>
        <FileTreeNode
          v-for="node in filteredTree"
          :key="node.path"
          :node="node"
          :changed-set="changedFilesSet"
          :selected-path="selectedFilePath"
          :force-expand="Boolean(fileSearch.trim())"
          @select-file="emit('select-file', $event)"
        />
      </div>
    </div>

    <!-- TAB 4: SELF-LEARNING GLOSSARY -->
    <div v-else class="flex min-h-0 flex-1 flex-col">
      <div class="flex items-center justify-between border-b border-hx-border px-3 py-2">
        <span class="text-[11.5px] text-hx-t3">业务关键词 &rarr; 代码标识符映射</span>
        <button
          type="button"
          :disabled="!repoStore.currentRepoId"
          class="flex items-center gap-1 rounded-md bg-hx-brand px-2 py-1 text-[11px] font-medium text-white hover:bg-hx-brand-hover disabled:opacity-50"
          @click="openGlossaryModal()"
        >
          <HelixIcon name="plus" :size="12" />
          <span>新增</span>
        </button>
      </div>

      <div class="flex-1 space-y-2 overflow-y-auto p-2.5">
        <div
          v-if="repoStore.glossary.length === 0"
          class="py-10 text-center text-[12px] leading-relaxed text-hx-t3"
        >
          暂无领域术语词表。任务通过沙箱测试后会自动沉淀，也可手动新增。
        </div>

        <div
          v-for="item in repoStore.glossary"
          :key="item.id"
          class="rounded-lg border border-hx-border bg-hx-surface p-2.5"
        >
          <div class="flex items-center justify-between gap-1">
            <span
              class="rounded px-1.5 py-0.5 text-[10px] font-medium"
              :class="
                item.sourceType === 'AUTO_LEARNED'
                  ? 'bg-hx-brand-soft text-hx-brand'
                  : 'bg-hx-subtle text-hx-t2'
              "
            >
              {{ item.sourceType === 'AUTO_LEARNED' ? '自学习沉淀' : '人工维护' }}
            </span>
            <div class="flex items-center gap-1.5 text-[11px] text-hx-t3">
              <span class="tabular-nums">验证 {{ item.verifiedCount }} · 命中 {{ item.hitCount }}</span>
              <button
                type="button"
                class="rounded p-0.5 hover:bg-hx-subtle hover:text-hx-brand"
                title="编辑词簇"
                @click="openGlossaryModal(item)"
              >
                <HelixIcon name="edit" :size="12" />
              </button>
              <button
                type="button"
                class="rounded p-0.5 hover:bg-hx-subtle hover:text-[var(--hx-danger)]"
                title="删除词簇"
                @click="handleDeleteGlossary(item)"
              >
                <HelixIcon name="trash" :size="12" />
              </button>
            </div>
          </div>

          <div class="mt-2 flex flex-wrap gap-1">
            <span
              v-for="kw in item.keywords"
              :key="kw"
              class="rounded bg-hx-brand-soft px-1.5 py-0.5 text-[11px] font-medium text-hx-brand"
            >
              {{ kw }}
            </span>
          </div>
          <div class="mt-1.5 flex flex-wrap gap-1 border-t border-dashed border-hx-border pt-1.5">
            <span
              v-for="ident in item.identifiers"
              :key="ident"
              class="rounded bg-hx-subtle px-1.5 py-0.5 font-mono text-[10.5px] text-hx-t1"
            >
              {{ ident }}
            </span>
          </div>
        </div>
      </div>
    </div>

    <!-- Manual Create Task Dialog -->
    <CreateTaskDialog
      v-model="createTaskVisible"
      :repo-id="repoStore.currentRepoId"
      @created="(id) => { activeTab = 'tasks'; emit('select-task', id); }"
    />

    <!-- C0409 Issue Duplicate Running Task Anti-Collision Dialog -->
    <el-dialog v-model="duplicateDialogVisible" title="检测到团队成员正在处理此 Issue" width="440px">
      <div v-if="duplicateInfo" class="space-y-3 text-[13px] text-hx-t2">
        <div
          class="flex items-start gap-2.5 rounded-lg border border-[var(--hx-warning)]/40 bg-[var(--hx-warning-soft)] p-3 text-hx-t1"
        >
          <HelixIcon name="alert" :size="17" class="mt-0.5 text-[var(--hx-warning)]" />
          <div>
            <strong>{{ duplicateInfo.ownerNickname }}</strong> 正在处理 Issue #{{ pendingIssue?.issueNumber }}（任务
            <span class="font-mono font-semibold">#{{ duplicateInfo.runningTaskId }}</span>，当前状态：{{
              taskStatusLabel(duplicateInfo.status)
            }}）。
          </div>
        </div>
        <p class="text-[12.5px] text-hx-t3">
          为避免团队成员重复消耗模型配额或产生代码冲突，建议直接查看对方的实时任务进展。
        </p>
      </div>
      <template #footer>
        <div class="flex justify-end gap-2">
          <el-button @click="forceCreateDuplicateTask">仍强制新建副本</el-button>
          <el-button type="primary" @click="jumpToRunningDuplicate">直达查看该任务</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- Glossary Add/Edit Dialog -->
    <el-dialog
      v-model="glossaryDialogVisible"
      :title="editingGlossaryId ? '编辑关键词映射词簇' : '新增关键词映射词簇'"
      width="460px"
    >
      <div class="space-y-3">
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">
            同义业务关键词（用逗号或换行分隔，每词至少 2 字符）
          </label>
          <el-input
            v-model="glossaryForm.keywordsText"
            type="textarea"
            :rows="2"
            placeholder="例如：优惠券, 满减券, 抵扣券"
          />
        </div>
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">
            强相关代码标识符（用逗号或换行分隔）
          </label>
          <el-input
            v-model="glossaryForm.identifiersText"
            type="textarea"
            :rows="2"
            placeholder="例如：CouponServiceImpl, calculateDiscount, OrderServiceImpl"
          />
        </div>
      </div>
      <template #footer>
        <el-button @click="glossaryDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingGlossary" @click="submitGlossary">保存</el-button>
      </template>
    </el-dialog>
  </aside>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { ApiError } from '@/api/client';
import { useAuthStore } from '@/stores/auth';
import { useRepoStore } from '@/stores/repo';
import { useTaskStore } from '@/stores/task';
import { useTeamStore } from '@/stores/team';
import {
  formatDuration,
  formatTokens,
  taskStatusLabel,
  taskStatusTone,
  taskTypeLabel
} from '@/utils/format';
import type {
  DuplicateIssueTaskData,
  FileTreeNodeResult,
  IssueItemResult,
  KeywordMappingResult
} from '@/types/api';
import HelixIcon from '@/components/icons/HelixIcon.vue';
import FileTreeNode from './FileTreeNode.vue';
import CreateTaskDialog from './CreateTaskDialog.vue';

const props = defineProps<{
  selectedFilePath: string;
}>();

const emit = defineEmits<{
  (e: 'select-task', taskId: number): void;
  (e: 'select-file', path: string): void;
}>();

const authStore = useAuthStore();
const repoStore = useRepoStore();
const taskStore = useTaskStore();
const teamStore = useTeamStore();

const activeTab = ref<'issues' | 'tasks' | 'files' | 'glossary'>('issues');
const expandedIssueIds = ref<Set<number>>(new Set());
const runningIssueNo = ref<number | null>(null);
const createTaskVisible = ref(false);
const fileSearch = ref('');

// C0409 duplicate state
const duplicateDialogVisible = ref(false);
const duplicateInfo = ref<DuplicateIssueTaskData | null>(null);
const pendingIssue = ref<IssueItemResult | null>(null);
const pendingTaskType = ref<string>('AUTO_REPAIR');

// Glossary dialog state
const glossaryDialogVisible = ref(false);
const editingGlossaryId = ref<number | null>(null);
const savingGlossary = ref(false);
const glossaryForm = reactive({
  keywordsText: '',
  identifiersText: ''
});

const tabs = computed(() => [
  { key: 'issues' as const, label: 'Issues', count: repoStore.issues.length },
  { key: 'tasks' as const, label: '任务', count: taskStore.tasks.length },
  { key: 'files' as const, label: '文件', count: 0 },
  { key: 'glossary' as const, label: '词表', count: repoStore.glossary.length }
]);

const otherMembers = computed(() =>
  teamStore.usageStats.filter((m) => m.userId !== authStore.user?.id)
);

const changedFilesSet = computed(() => new Set(taskStore.changedFiles));

function filterNodes(nodes: FileTreeNodeResult[], q: string): FileTreeNodeResult[] {
  if (!q) return nodes;
  const lower = q.toLowerCase();
  const out: FileTreeNodeResult[] = [];
  for (const node of nodes) {
    if (node.directory) {
      const children = filterNodes(node.children || [], q);
      if (children.length > 0 || node.name.toLowerCase().includes(lower)) {
        out.push({ ...node, children });
      }
    } else if (
      node.name.toLowerCase().includes(lower) ||
      node.path.toLowerCase().includes(lower)
    ) {
      out.push(node);
    }
  }
  return out;
}

const filteredTree = computed(() => filterNodes(repoStore.fileTree, fileSearch.value.trim()));

function statusBadgeClass(status: string): string {
  const tone = taskStatusTone(status);
  if (tone === 'success') return 'bg-[var(--hx-success-soft)] text-[var(--hx-success)]';
  if (tone === 'warning') return 'bg-[var(--hx-warning-soft)] text-[var(--hx-warning)]';
  if (tone === 'danger') return 'bg-[var(--hx-danger-soft)] text-[var(--hx-danger)]';
  if (tone === 'neutral') return 'bg-hx-subtle text-hx-t3';
  return 'bg-hx-brand-soft text-hx-brand';
}

function toggleIssueExpand(id: number) {
  const next = new Set(expandedIssueIds.value);
  if (next.has(id)) next.delete(id);
  else next.add(id);
  expandedIssueIds.value = next;
}

function changeIssueState(st: 'open' | 'closed' | 'all') {
  if (repoStore.currentRepoId) {
    repoStore.fetchIssues(repoStore.currentRepoId, st);
  }
}

async function handleSyncIssues() {
  try {
    await repoStore.syncIssues();
    ElMessage.success('Issue 同步完成');
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '同步 Issue 失败');
  }
}

async function triggerIssueRun(
  issue: IssueItemResult,
  taskType: 'AUTO_REPAIR' | 'DIAGNOSE_ONLY',
  forceDuplicate: boolean
) {
  if (!repoStore.currentRepoId) return;
  runningIssueNo.value = issue.issueNumber;
  try {
    const created = await taskStore.runFromIssue(repoStore.currentRepoId, issue.issueNumber, {
      taskType,
      forceDuplicate
    });
    activeTab.value = 'tasks';
    emit('select-task', created.id);
    ElMessage.success(`已基于 Issue #${issue.issueNumber} 发起任务 #${created.id}`);
  } catch (err: unknown) {
    if (err instanceof ApiError && err.code === 'C0409' && err.data) {
      duplicateInfo.value = err.data as DuplicateIssueTaskData;
      pendingIssue.value = issue;
      pendingTaskType.value = taskType;
      duplicateDialogVisible.value = true;
    } else {
      ElMessage.error(err instanceof Error ? err.message : '发起任务失败');
    }
  } finally {
    runningIssueNo.value = null;
  }
}

function jumpToRunningDuplicate() {
  if (duplicateInfo.value) {
    duplicateDialogVisible.value = false;
    activeTab.value = 'tasks';
    emit('select-task', duplicateInfo.value.runningTaskId);
  }
}

async function forceCreateDuplicateTask() {
  if (!pendingIssue.value) return;
  duplicateDialogVisible.value = false;
  await triggerIssueRun(
    pendingIssue.value,
    pendingTaskType.value as 'AUTO_REPAIR' | 'DIAGNOSE_ONLY',
    true
  );
}

function reloadTasks() {
  taskStore.fetchTasks(repoStore.currentRepoId ?? undefined);
}

function openGlossaryModal(item?: KeywordMappingResult) {
  if (item) {
    editingGlossaryId.value = item.id;
    glossaryForm.keywordsText = item.keywords.join(', ');
    glossaryForm.identifiersText = item.identifiers.join(', ');
  } else {
    editingGlossaryId.value = null;
    glossaryForm.keywordsText = '';
    glossaryForm.identifiersText = '';
  }
  glossaryDialogVisible.value = true;
}

function splitTokens(raw: string): string[] {
  return raw
    .split(/[,，\n]+/)
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
}

async function submitGlossary() {
  const keywords = splitTokens(glossaryForm.keywordsText);
  const identifiers = splitTokens(glossaryForm.identifiersText);
  if (keywords.length === 0 || identifiers.length === 0) {
    ElMessage.warning('请至少填写一个业务关键词和一个代码标识符');
    return;
  }
  savingGlossary.value = true;
  try {
    if (editingGlossaryId.value) {
      await repoStore.updateGlossary(editingGlossaryId.value, keywords, identifiers);
      ElMessage.success('词簇已更新');
    } else {
      await repoStore.createGlossary(keywords, identifiers);
      ElMessage.success('词簇已保存');
    }
    glossaryDialogVisible.value = false;
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '保存词表失败');
  } finally {
    savingGlossary.value = false;
  }
}

async function handleDeleteGlossary(item: KeywordMappingResult) {
  try {
    await ElMessageBox.confirm('确认删除这条领域关键词映射词簇？', '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    });
    await repoStore.deleteGlossary(item.id);
    ElMessage.success('词簇已删除');
  } catch (err: unknown) {
    if (err !== 'cancel' && err instanceof Error) {
      ElMessage.error(err.message);
    }
  }
}

defineExpose({
  switchTab(tab: 'issues' | 'tasks' | 'files' | 'glossary') {
    activeTab.value = tab;
  },
  openCreateTask() {
    createTaskVisible.value = true;
  }
});
</script>
