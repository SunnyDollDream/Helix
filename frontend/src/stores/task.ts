import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { fetchEventSource } from '@microsoft/fetch-event-source';
import { taskApi } from '@/api/endpoints';
import { getStoredToken } from '@/api/client';
import { isTerminalStatus } from '@/utils/format';
import { useAuthStore } from './auth';
import { useRepoStore } from './repo';
import type {
  CreatePrResult,
  MergeCheckResult,
  PrMarkdownResult,
  TaskCommentResult,
  TaskDetailResult,
  TaskDiffResult,
  TaskPatchSnapshotResult,
  TaskSummaryResult,
  TaskToolLogResult,
  TaskTraceResult
} from '@/types/api';

export interface SseTimelineEvent {
  id: number;
  eventType: string;
  timestamp: string;
  payload: Record<string, unknown>;
}

const MAX_SANDBOX_LOG_LINES = 800;

export const useTaskStore = defineStore('task', () => {
  const tasks = ref<TaskSummaryResult[]>([]);
  const filterCreatorId = ref<number | undefined>(undefined);
  const filterStatus = ref<string>('');
  const loadingTasks = ref(false);

  const currentTaskId = ref<number | null>(null);
  const currentTask = ref<TaskDetailResult | null>(null);
  const loadingDetail = ref(false);

  const diffResult = ref<TaskDiffResult | null>(null);
  const traces = ref<TaskTraceResult[]>([]);
  const toolLogs = ref<TaskToolLogResult[]>([]);
  const snapshots = ref<TaskPatchSnapshotResult[]>([]);
  const comments = ref<TaskCommentResult[]>([]);
  const sandboxLogs = ref<string[]>([]);
  const liveEvents = ref<SseTimelineEvent[]>([]);
  const sseConnected = ref(false);
  const activeAgentHint = ref<string>('');
  const lastEventId = ref<number>(0);

  let streamAbort: AbortController | null = null;
  let refreshTimer: ReturnType<typeof setTimeout> | null = null;

  const changedFiles = computed(() => {
    if (diffResult.value?.changedFiles?.length) {
      return diffResult.value.changedFiles;
    }
    const latest = snapshots.value[snapshots.value.length - 1];
    return latest?.changedFiles || [];
  });

  const latestSnapshot = computed(() =>
    snapshots.value.length > 0 ? snapshots.value[snapshots.value.length - 1] : null
  );

  function disconnectStream(): void {
    if (streamAbort) {
      streamAbort.abort();
      streamAbort = null;
    }
    if (refreshTimer) {
      clearTimeout(refreshTimer);
      refreshTimer = null;
    }
    sseConnected.value = false;
  }

  function scheduleThrottledSync(taskId: number, includeDiff = false): void {
    if (refreshTimer) return;
    refreshTimer = setTimeout(async () => {
      refreshTimer = null;
      if (currentTaskId.value !== taskId) return;
      const jobs: Promise<unknown>[] = [
        fetchTaskDetail(taskId),
        fetchTraces(taskId),
        fetchToolLogs(taskId),
        fetchSnapshots(taskId)
      ];
      if (includeDiff) {
        jobs.push(fetchDiff(taskId));
      }
      await Promise.allSettled(jobs);
    }, 350);
  }

  async function fetchTasks(repoId?: number): Promise<TaskSummaryResult[]> {
    loadingTasks.value = true;
    try {
      const list = await taskApi.list({
        repoId,
        createdBy: filterCreatorId.value,
        status: filterStatus.value || undefined
      });
      tasks.value = list;
      return list;
    } finally {
      loadingTasks.value = false;
    }
  }

  async function selectTask(taskId: number): Promise<TaskDetailResult | null> {
    disconnectStream();
    currentTaskId.value = taskId;
    sandboxLogs.value = [];
    liveEvents.value = [];
    activeAgentHint.value = '';
    lastEventId.value = 0;

    loadingDetail.value = true;
    try {
      const detail = await fetchTaskDetail(taskId);
      await Promise.allSettled([
        fetchDiff(taskId),
        fetchTraces(taskId),
        fetchToolLogs(taskId),
        fetchSnapshots(taskId),
        fetchComments(taskId)
      ]);
      connectTaskStream(taskId);
      return detail;
    } finally {
      loadingDetail.value = false;
    }
  }

  async function fetchTaskDetail(taskId: number): Promise<TaskDetailResult> {
    const detail = await taskApi.getDetail(taskId);
    if (currentTaskId.value === taskId) {
      currentTask.value = detail;
    }
    const idx = tasks.value.findIndex((t) => t.id === taskId);
    if (idx >= 0) {
      tasks.value[idx] = {
        ...tasks.value[idx],
        status: detail.status,
        riskLevel: detail.riskLevel,
        currentRound: detail.currentRound,
        totalTokens: detail.totalTokens,
        durationMs: detail.durationMs,
        prUrl: detail.prUrl,
        finishedAt: detail.finishedAt
      };
    }
    return detail;
  }

  async function fetchDiff(taskId: number): Promise<void> {
    try {
      const res = await taskApi.getDiff(taskId);
      if (currentTaskId.value === taskId) {
        diffResult.value = res;
      }
    } catch {
      if (currentTaskId.value === taskId) {
        diffResult.value = null;
      }
    }
  }

  async function fetchTraces(taskId: number): Promise<void> {
    try {
      const res = await taskApi.listTraces(taskId);
      if (currentTaskId.value === taskId) {
        traces.value = res;
      }
    } catch {
      // keep existing
    }
  }

  async function fetchToolLogs(taskId: number): Promise<void> {
    try {
      const res = await taskApi.listToolLogs(taskId);
      if (currentTaskId.value === taskId) {
        toolLogs.value = res;
      }
    } catch {
      // keep existing
    }
  }

  async function fetchSnapshots(taskId: number): Promise<void> {
    try {
      const res = await taskApi.listSnapshots(taskId);
      if (currentTaskId.value === taskId) {
        snapshots.value = res;
      }
    } catch {
      // keep existing
    }
  }

  async function fetchComments(taskId: number): Promise<void> {
    try {
      const res = await taskApi.listComments(taskId);
      if (currentTaskId.value === taskId) {
        comments.value = res;
      }
    } catch {
      // keep existing
    }
  }

  function connectTaskStream(taskId: number): void {
    disconnectStream();
    const token = getStoredToken();
    if (!token) return;

    const controller = new AbortController();
    streamAbort = controller;
    const url = `/api/tasks/${taskId}/events?afterEventId=${lastEventId.value}`;

    fetchEventSource(url, {
      method: 'GET',
      headers: {
        Authorization: `Bearer ${token}`,
        Accept: 'text/event-stream'
      },
      signal: controller.signal,
      openWhenHidden: true,
      async onopen(response) {
        if (response.ok) {
          sseConnected.value = true;
          return;
        }
        sseConnected.value = false;
        throw new Error(`SSE HTTP ${response.status}`);
      },
      onmessage(msg) {
        if (currentTaskId.value !== taskId) return;
        const parsedId = Number(msg.id || 0);
        if (parsedId > 0) {
          if (parsedId <= lastEventId.value) return;
          lastEventId.value = parsedId;
        }

        const eventType = msg.event || 'MESSAGE';
        let payload: Record<string, unknown> = {};
        if (msg.data) {
          try {
            payload = JSON.parse(msg.data) as Record<string, unknown>;
          } catch {
            payload = { raw: msg.data };
          }
        }

        if (eventType === 'SANDBOX_LOG') {
          const line = String(payload.line ?? '');
          if (line) {
            sandboxLogs.value.push(line);
            if (sandboxLogs.value.length > MAX_SANDBOX_LOG_LINES) {
              sandboxLogs.value.splice(0, sandboxLogs.value.length - MAX_SANDBOX_LOG_LINES);
            }
          }
          return;
        }

        liveEvents.value.push({
          id: parsedId || Date.now() + Math.random(),
          eventType,
          timestamp: new Date().toISOString(),
          payload
        });
        if (liveEvents.value.length > 300) {
          liveEvents.value.splice(0, liveEvents.value.length - 300);
        }

        if (eventType === 'AGENT_STARTED') {
          activeAgentHint.value = String(payload.agentRole || '');
        } else if (eventType === 'AGENT_COMPLETED') {
          activeAgentHint.value = '';
          scheduleThrottledSync(taskId, false);
        } else if (eventType === 'TOOL_CALLED' || eventType === 'TOOL_RESULT') {
          scheduleThrottledSync(taskId, false);
        } else if (eventType === 'DIFF_UPDATED') {
          scheduleThrottledSync(taskId, true);
        } else if (eventType === 'HUMAN_CONFIRM_REQUIRED') {
          scheduleThrottledSync(taskId, false);
        } else if (eventType === 'STATE_CHANGED') {
          const nextStatus = String(payload.status || '');
          if (currentTask.value && nextStatus) {
            currentTask.value.status = nextStatus;
          }
          scheduleThrottledSync(taskId, true);
          if (isTerminalStatus(nextStatus)) {
            activeAgentHint.value = '';
            const authStore = useAuthStore();
            const repoStore = useRepoStore();
            authStore.fetchMe();
            if (currentTask.value?.repoId) {
              repoStore.fetchIssues(currentTask.value.repoId);
              if (nextStatus === 'COMPLETED') {
                repoStore.fetchGlossary(currentTask.value.repoId);
              }
            }
          }
        }
      },
      onclose() {
        sseConnected.value = false;
      },
      onerror(err) {
        sseConnected.value = false;
        if (controller.signal.aborted || isTerminalStatus(currentTask.value?.status)) {
          throw err;
        }
        return 3000;
      }
    }).catch(() => {
      sseConnected.value = false;
    });
  }

  async function createTask(payload: {
    repoId: number;
    title: string;
    taskType?: string;
    description: string;
    modelPreset?: string;
    requireApproval?: boolean;
    maxRepairRounds?: number;
  }): Promise<TaskDetailResult> {
    const created = await taskApi.create(payload);
    await fetchTasks(payload.repoId);
    await selectTask(created.id);
    return created;
  }

  async function runFromIssue(
    repoId: number,
    issueNumber: number,
    payload?: {
      taskType?: string;
      modelPreset?: string;
      requireApproval?: boolean;
      forceDuplicate?: boolean;
    }
  ): Promise<TaskDetailResult> {
    const created = await taskApi.runFromIssue(repoId, issueNumber, payload);
    const repoStore = useRepoStore();
    await Promise.all([fetchTasks(repoId), repoStore.fetchIssues(repoId)]);
    await selectTask(created.id);
    return created;
  }

  async function cancelTask(taskId: number): Promise<TaskDetailResult> {
    const updated = await taskApi.cancel(taskId);
    currentTask.value = updated;
    await fetchTasks(updated.repoId);
    return updated;
  }

  async function confirmTask(
    taskId: number,
    action: 'APPROVE' | 'REJECT',
    comment: string
  ): Promise<TaskDetailResult> {
    const updated = await taskApi.confirm(taskId, action, comment);
    currentTask.value = updated;
    connectTaskStream(taskId);
    return updated;
  }

  async function addComment(taskId: number, content: string): Promise<TaskCommentResult> {
    const created = await taskApi.addComment(taskId, content);
    comments.value.push(created);
    return created;
  }

  async function checkMerge(taskId: number): Promise<MergeCheckResult> {
    const res = await taskApi.checkMerge(taskId);
    await Promise.allSettled([fetchTaskDetail(taskId), fetchDiff(taskId), fetchSnapshots(taskId)]);
    return res;
  }

  async function resolveConflict(taskId: number, modelPreset?: string): Promise<TaskDetailResult> {
    const child = await taskApi.resolveConflict(taskId, modelPreset);
    await fetchTasks(child.repoId);
    await selectTask(child.id);
    return child;
  }

  async function createPr(
    taskId: number,
    payload?: {
      draft?: boolean;
      allowConflictDraft?: boolean;
      title?: string;
      commitMessage?: string;
    }
  ): Promise<CreatePrResult> {
    const res = await taskApi.createPr(taskId, payload);
    await fetchTaskDetail(taskId);
    return res;
  }

  async function getPrMarkdown(taskId: number): Promise<PrMarkdownResult> {
    return taskApi.getPrMarkdown(taskId);
  }

  async function exportPatch(taskId: number): Promise<string> {
    return taskApi.exportPatch(taskId);
  }

  function resetSelection(): void {
    disconnectStream();
    currentTaskId.value = null;
    currentTask.value = null;
    diffResult.value = null;
    traces.value = [];
    toolLogs.value = [];
    snapshots.value = [];
    comments.value = [];
    sandboxLogs.value = [];
    liveEvents.value = [];
  }

  return {
    tasks,
    filterCreatorId,
    filterStatus,
    loadingTasks,
    currentTaskId,
    currentTask,
    loadingDetail,
    diffResult,
    traces,
    toolLogs,
    snapshots,
    comments,
    sandboxLogs,
    liveEvents,
    sseConnected,
    activeAgentHint,
    changedFiles,
    latestSnapshot,
    fetchTasks,
    selectTask,
    fetchTaskDetail,
    fetchDiff,
    fetchTraces,
    fetchToolLogs,
    fetchSnapshots,
    fetchComments,
    connectTaskStream,
    disconnectStream,
    createTask,
    runFromIssue,
    cancelTask,
    confirmTask,
    addComment,
    checkMerge,
    resolveConflict,
    createPr,
    getPrMarkdown,
    exportPatch,
    resetSelection
  };
});
