import { apiRequest, downloadBlob } from './client';
import type {
  ActivityItemResult,
  CreatePrResult,
  CurrentUserResult,
  EvalDatasetInfoResult,
  EvalRunDetailResult,
  EvalRunResult,
  FileContentResult,
  FileTreeNodeResult,
  IssueItemResult,
  KeywordMappingResult,
  LoginResult,
  MemberUsageStatResult,
  MergeCheckResult,
  PrMarkdownResult,
  RepoIndexSummaryResult,
  RepoSummaryResult,
  SettingsResult,
  TaskCommentResult,
  TaskDetailResult,
  TaskDiffResult,
  TaskPatchSnapshotResult,
  TaskSummaryResult,
  TaskToolLogResult,
  TaskTraceResult,
  UpdateSettingsRequest,
  UserSummaryResult
} from '@/types/api';

export const authApi = {
  login(username: string, password: string) {
    return apiRequest<LoginResult>('/api/auth/login', {
      method: 'POST',
      body: { username, password },
      skipAuthRedirect: true
    });
  },
  me() {
    return apiRequest<CurrentUserResult>('/api/auth/me');
  },
  changePassword(oldPassword: string, newPassword: string) {
    return apiRequest<void>('/api/auth/password', {
      method: 'PUT',
      body: { oldPassword, newPassword }
    });
  }
};

export const userApi = {
  list() {
    return apiRequest<UserSummaryResult[]>('/api/users');
  },
  create(payload: {
    username: string;
    nickname: string;
    password: string;
    role: string;
    dailyTokenLimit?: number | null;
  }) {
    return apiRequest<UserSummaryResult>('/api/users', {
      method: 'POST',
      body: payload
    });
  },
  updateStatus(id: number, enabled: boolean) {
    return apiRequest<UserSummaryResult>(`/api/users/${id}/status`, {
      method: 'PUT',
      body: { enabled }
    });
  },
  resetPassword(id: number, newPassword: string) {
    return apiRequest<void>(`/api/users/${id}/reset-password`, {
      method: 'PUT',
      body: { newPassword }
    });
  },
  updateQuota(id: number, dailyTokenLimit: number) {
    return apiRequest<UserSummaryResult>(`/api/users/${id}/quota`, {
      method: 'PUT',
      body: { dailyTokenLimit }
    });
  },
  resetQuota(id: number) {
    return apiRequest<UserSummaryResult>(`/api/users/${id}/reset-quota`, {
      method: 'POST'
    });
  }
};

export const teamApi = {
  listActivities(params?: { userId?: number; repoId?: number; actionType?: string; limit?: number }) {
    return apiRequest<ActivityItemResult[]>('/api/activities', { params });
  },
  listUsageStats() {
    return apiRequest<MemberUsageStatResult[]>('/api/stats/usage');
  },
  getSettings() {
    return apiRequest<SettingsResult>('/api/settings');
  },
  updateSettings(payload: UpdateSettingsRequest) {
    return apiRequest<SettingsResult>('/api/settings', {
      method: 'PUT',
      body: payload
    });
  }
};

export const repoApi = {
  list() {
    return apiRequest<RepoSummaryResult[]>('/api/repos');
  },
  get(id: number) {
    return apiRequest<RepoSummaryResult>(`/api/repos/${id}`);
  },
  importRepo(payload: {
    repoUrl: string;
    name?: string;
    branch?: string;
    platformType?: string;
  }) {
    return apiRequest<RepoSummaryResult>('/api/repos/import', {
      method: 'POST',
      body: payload
    });
  },
  remove(id: number) {
    return apiRequest<void>(`/api/repos/${id}`, { method: 'DELETE' });
  },
  reindex(id: number) {
    return apiRequest<RepoIndexSummaryResult>(`/api/repos/${id}/reindex`, { method: 'POST' });
  },
  getFileTree(id: number) {
    return apiRequest<FileTreeNodeResult[]>(`/api/repos/${id}/tree`);
  },
  readFile(id: number, path: string) {
    return apiRequest<FileContentResult>(`/api/repos/${id}/file`, {
      params: { path }
    });
  },
  listIssues(repoId: number, state = 'open') {
    return apiRequest<IssueItemResult[]>(`/api/repos/${repoId}/issues`, {
      params: { state }
    });
  },
  syncIssues(repoId: number) {
    return apiRequest<IssueItemResult[]>(`/api/repos/${repoId}/issues/sync`, {
      method: 'POST'
    });
  },
  listGlossary(repoId: number) {
    return apiRequest<KeywordMappingResult[]>(`/api/repos/${repoId}/glossary`);
  },
  createGlossary(repoId: number, payload: { keywords: string[]; identifiers: string[] }) {
    return apiRequest<KeywordMappingResult>(`/api/repos/${repoId}/glossary`, {
      method: 'POST',
      body: payload
    });
  },
  updateGlossary(
    repoId: number,
    mappingId: number,
    payload: { keywords: string[]; identifiers: string[] }
  ) {
    return apiRequest<KeywordMappingResult>(`/api/repos/${repoId}/glossary/${mappingId}`, {
      method: 'PUT',
      body: payload
    });
  },
  deleteGlossary(repoId: number, mappingId: number) {
    return apiRequest<void>(`/api/repos/${repoId}/glossary/${mappingId}`, {
      method: 'DELETE'
    });
  }
};

export const taskApi = {
  list(params?: { repoId?: number; createdBy?: number; status?: string }) {
    return apiRequest<TaskSummaryResult[]>('/api/tasks', { params });
  },
  getDetail(id: number) {
    return apiRequest<TaskDetailResult>(`/api/tasks/${id}`);
  },
  create(payload: {
    repoId: number;
    title: string;
    taskType?: string;
    description: string;
    modelPreset?: string;
    requireApproval?: boolean;
    maxRepairRounds?: number;
  }) {
    return apiRequest<TaskDetailResult>('/api/tasks', {
      method: 'POST',
      body: payload
    });
  },
  runFromIssue(
    repoId: number,
    issueNumber: number,
    payload?: {
      taskType?: string;
      modelPreset?: string;
      requireApproval?: boolean;
      forceDuplicate?: boolean;
    }
  ) {
    return apiRequest<TaskDetailResult>(`/api/repos/${repoId}/issues/${issueNumber}/run`, {
      method: 'POST',
      body: payload || {}
    });
  },
  cancel(id: number) {
    return apiRequest<TaskDetailResult>(`/api/tasks/${id}/cancel`, { method: 'POST' });
  },
  confirm(id: number, action: 'APPROVE' | 'REJECT', comment: string) {
    return apiRequest<TaskDetailResult>(`/api/tasks/${id}/confirm`, {
      method: 'POST',
      body: { action, comment }
    });
  },
  getDiff(id: number) {
    return apiRequest<TaskDiffResult>(`/api/tasks/${id}/diff`);
  },
  listTraces(id: number) {
    return apiRequest<TaskTraceResult[]>(`/api/tasks/${id}/traces`);
  },
  listToolLogs(id: number) {
    return apiRequest<TaskToolLogResult[]>(`/api/tasks/${id}/tools`);
  },
  listSnapshots(id: number) {
    return apiRequest<TaskPatchSnapshotResult[]>(`/api/tasks/${id}/snapshots`);
  },
  listComments(id: number) {
    return apiRequest<TaskCommentResult[]>(`/api/tasks/${id}/comments`);
  },
  addComment(id: number, content: string) {
    return apiRequest<TaskCommentResult>(`/api/tasks/${id}/comments`, {
      method: 'POST',
      body: { content }
    });
  },
  checkMerge(id: number) {
    return apiRequest<MergeCheckResult>(`/api/tasks/${id}/check-merge`, { method: 'POST' });
  },
  resolveConflict(id: number, modelPreset?: string) {
    return apiRequest<TaskDetailResult>(`/api/tasks/${id}/resolve-conflict`, {
      method: 'POST',
      body: modelPreset ? { modelPreset } : {}
    });
  },
  createPr(
    id: number,
    payload?: {
      draft?: boolean;
      allowConflictDraft?: boolean;
      title?: string;
      commitMessage?: string;
    }
  ) {
    return apiRequest<CreatePrResult>(`/api/tasks/${id}/create-pr`, {
      method: 'POST',
      body: payload || {}
    });
  },
  getPrMarkdown(id: number) {
    return apiRequest<PrMarkdownResult>(`/api/tasks/${id}/pr-markdown`);
  },
  exportPatch(id: number) {
    return downloadBlob(`/api/tasks/${id}/export-patch`, {
      method: 'POST',
      fallbackFilename: `helix-task-${id}.patch`
    });
  }
};

export const evalApi = {
  listDatasets() {
    return apiRequest<EvalDatasetInfoResult[]>('/api/eval/datasets');
  },
  listRuns(experimentMode?: string) {
    return apiRequest<EvalRunResult[]>('/api/eval/runs', {
      params: { experimentMode }
    });
  },
  startRun(payload: {
    name?: string;
    datasetPath?: string;
    experimentMode: string;
    modelPreset?: string;
    repoId?: number | null;
    maxCases?: number | null;
    caseIds?: string[];
  }) {
    return apiRequest<EvalRunResult>('/api/eval/runs', {
      method: 'POST',
      body: payload
    });
  },
  getRunSummary(runId: number) {
    return apiRequest<EvalRunDetailResult>(`/api/eval/runs/${runId}/summary`);
  },
  exportRun(runId: number, format: 'csv' | 'markdown', compareRunIds?: number[]) {
    const ext = format === 'markdown' ? 'md' : 'csv';
    return downloadBlob(`/api/eval/runs/${runId}/export`, {
      method: 'GET',
      params: {
        format,
        compareRunIds:
          compareRunIds && compareRunIds.length > 0 ? compareRunIds.join(',') : undefined
      },
      fallbackFilename: `helix-eval-run-${runId}.${ext}`
    });
  }
};
