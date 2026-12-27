export interface CommonResult<T> {
  code: string;
  message: string;
  data: T;
}

export interface CurrentUserResult {
  id: number;
  username: string;
  nickname: string;
  role: 'ADMIN' | 'MEMBER' | string;
  enabled: boolean;
  todayUsedTokens: number;
  dailyTokenLimit: number;
  quotaExceeded: boolean;
}

export interface LoginResult {
  token: string;
  user: CurrentUserResult;
}

export interface UserSummaryResult {
  id: number;
  username: string;
  nickname: string;
  role: 'ADMIN' | 'MEMBER' | string;
  enabled: boolean;
  todayUsedTokens: number;
  dailyTokenLimit: number;
  quotaExceeded: boolean;
  quotaResetAt: string | null;
  createdAt: string;
}

export interface ActivityItemResult {
  id: number;
  userId: number;
  username: string;
  nickname: string;
  actionType: string;
  repoId: number | null;
  taskId: number | null;
  issueNumber: number | null;
  summary: string;
  detailJson: string | null;
  createdAt: string;
}

export interface MemberUsageStatResult {
  userId: number;
  username: string;
  nickname: string;
  role: string;
  todayUsedTokens: number;
  dailyTokenLimit: number;
  totalUsedTokens: number;
  totalTaskCount: number;
  completedTaskCount: number;
}

export interface SettingsResult {
  defaultModelPreset: 'PRO' | 'FLASH' | string;
  modelPro: string;
  modelFlash: string;
  embeddingModel: string;
  defaultMaxRepairRounds: number;
  maxLlmCallsPerTask: number;
  riskFileThreshold: number;
  riskCochangeConfidence: number;
  defaultDailyTokenLimit: number;
  gitHistoryScanLimit: number;
  githubPatConfigured: boolean;
  githubPatMasked: string;
}

export interface UpdateSettingsRequest {
  defaultModelPreset?: string;
  defaultMaxRepairRounds?: number;
  maxLlmCallsPerTask?: number;
  riskFileThreshold?: number;
  riskCochangeConfidence?: number;
  defaultDailyTokenLimit?: number;
  gitHistoryScanLimit?: number;
  githubPat?: string | null;
}

export interface RepoSummaryResult {
  id: number;
  name: string;
  platformType: 'LOCAL_DEMO' | 'GITHUB' | 'GITEE' | 'GITLAB' | string;
  repoUrl: string;
  ownerName: string | null;
  repoSlug: string | null;
  defaultBranch: string;
  lastCommitHash: string | null;
  jdkVersion: string | null;
  buildTool: string;
  indexStatus: 'PENDING' | 'INDEXING' | 'READY' | 'FAILED' | string;
  indexError: string | null;
  fileCount: number;
  symbolCount: number;
  indexedAt: string | null;
  createdBy: number;
  createdByNickname: string;
  createdAt: string;
}

export interface RepoIndexSummaryResult {
  repoId: number;
  indexStatus: string;
  fileCount: number;
  symbolCount: number;
  callEdgeCount: number;
  vectorChunkCount: number;
  cochangePairCount: number;
  evolutionFileCount: number;
  fixHistoryCount: number;
  durationMs: number;
}

export interface FileTreeNodeResult {
  name: string;
  path: string;
  directory: boolean;
  size: number;
  children: FileTreeNodeResult[];
}

export interface FileContentResult {
  path: string;
  content: string;
  lineCount: number;
}

export interface KeywordMappingResult {
  id: number;
  repoId: number;
  keywords: string[];
  identifiers: string[];
  sourceType: 'AUTO_LEARNED' | 'MANUAL' | string;
  sourceTaskId: number | null;
  hitCount: number;
  verifiedCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface IssueCommentResult {
  author: string;
  body: string;
  createdAt: string;
}

export interface IssueTaskBadgeResult {
  taskId: number;
  status: string;
  ownerUserId: number;
  ownerNickname: string;
  prUrl: string | null;
  updatedAt: string;
}

export interface IssueItemResult {
  id: number;
  repoId: number;
  issueNumber: number;
  title: string;
  body: string | null;
  state: 'open' | 'closed' | string;
  authorLogin: string | null;
  labels: string[];
  comments: IssueCommentResult[];
  commentCount: number;
  htmlUrl: string | null;
  issueUpdatedAt: string | null;
  syncedAt: string;
  activeTask: IssueTaskBadgeResult | null;
  latestTask: IssueTaskBadgeResult | null;
}

export interface CodeEvidence {
  filePath: string;
  startLine: number;
  endLine: number;
  snippet: string;
  reason: string;
}

export interface SuspectCommit {
  commitHash: string;
  author: string;
  message: string;
  relevance: string;
}

export interface DiagnosisReport {
  rootCauses: string[];
  evidences: CodeEvidence[];
  suspectCommits: SuspectCommit[];
  impactedFiles: string[];
  relatedTestFiles: string[];
  confidence: number;
}

export interface PlanStep {
  order: number;
  targetFile: string;
  action: 'MODIFY' | 'CREATE' | 'ADD_TEST' | string;
  description: string;
}

export interface FixPlan {
  summary: string;
  steps: PlanStep[];
  plannedTestCases: string[];
  targetFiles: string[];
  llmSuggestedRiskLevel: string;
  riskReason: string;
}

export interface CodeReviewReport {
  overallRating: 'APPROVE' | 'APPROVE_WITH_NOTES' | 'REQUEST_CHANGES' | string;
  recommendMerge: boolean;
  summary: string;
  potentialSideEffects: string[];
  cochangeOmissionWarnings: string[];
  testCoverageAssessment: string;
}

export interface TestFailureDetail {
  testClass: string;
  testMethod: string;
  errorType: string;
  message: string;
  stackTrace: string;
}

export interface VerificationReport {
  compilePassed: boolean;
  targetedPassed: boolean;
  regressionPassed: boolean;
  allPassed: boolean;
  testsRun: number;
  testsPassed: number;
  testsFailed: number;
  testsSkipped: number;
  failures: TestFailureDetail[];
  logTail: string | null;
  durationMs: number;
  sandboxError: string | null;
}

export type TaskStatus =
  | 'CREATED'
  | 'ANALYZING'
  | 'PLANNING'
  | 'WAITING_CONFIRMATION'
  | 'IMPLEMENTING'
  | 'TESTING'
  | 'REPAIRING'
  | 'REVIEWING'
  | 'NEED_HUMAN_REVIEW'
  | 'COMPLETED'
  | 'FAILED'
  | 'CANCELLED';

export interface TaskSummaryResult {
  id: number;
  repoId: number;
  repoName: string;
  parentTaskId: number | null;
  title: string;
  taskType: 'DIAGNOSE_ONLY' | 'TEST_GEN' | 'AUTO_REPAIR' | 'CONFLICT_RESOLVE' | string;
  issueNumber: number | null;
  status: TaskStatus | string;
  riskLevel: 'LOW' | 'MEDIUM' | 'HIGH' | null;
  modelPreset: string;
  currentRound: number;
  maxRepairRounds: number;
  totalTokens: number;
  durationMs: number;
  prUrl: string | null;
  createdBy: number;
  createdByNickname: string;
  createdAt: string;
  finishedAt: string | null;
}

export interface TaskDetailResult {
  id: number;
  repoId: number;
  repoName: string;
  parentTaskId: number | null;
  title: string;
  taskType: 'DIAGNOSE_ONLY' | 'TEST_GEN' | 'AUTO_REPAIR' | 'CONFLICT_RESOLVE' | string;
  description: string;
  issueNumber: number | null;
  issueUrl: string | null;
  baseBranch: string;
  taskBranch: string;
  modelPreset: string;
  requireApproval: boolean;
  maxRepairRounds: number;
  currentRound: number;
  status: TaskStatus | string;
  riskLevel: 'LOW' | 'MEDIUM' | 'HIGH' | null;
  riskWarnings: string[];
  diagnosis: DiagnosisReport | null;
  fixPlan: FixPlan | null;
  review: CodeReviewReport | null;
  prUrl: string | null;
  prNumber: number | null;
  errorMessage: string | null;
  totalPromptTokens: number;
  totalCompletionTokens: number;
  totalTokens: number;
  llmCallCount: number;
  durationMs: number;
  createdBy: number;
  createdByNickname: string;
  approvedBy: number | null;
  approvedByNickname: string | null;
  approvalComment: string | null;
  approvedAt: string | null;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
}

export interface TaskDiffResult {
  taskId: number;
  taskBranch: string;
  changedFiles: string[];
  unifiedDiff: string;
}

export interface TaskTraceResult {
  id: number;
  taskId: number;
  stepOrder: number;
  roundNo: number;
  agentRole: string;
  modelName: string;
  promptSummary: string | null;
  outputJson: string | null;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  latencyMs: number;
  success: boolean;
  errorMessage: string | null;
  createdAt: string;
}

export interface TaskToolLogResult {
  id: number;
  taskId: number;
  agentRole: string;
  toolName: string;
  argsJson: string | null;
  resultSummary: string | null;
  success: boolean;
  latencyMs: number;
  createdAt: string;
}

export interface TaskPatchSnapshotResult {
  id: number;
  taskId: number;
  roundNo: number;
  changedFiles: string[];
  diffContent: string;
  compilePassed: boolean;
  testsRun: number;
  testsPassed: number;
  testsFailed: number;
  testReport: VerificationReport | null;
  createdAt: string;
}

export interface TaskCommentResult {
  id: number;
  taskId: number;
  userId: number;
  username: string;
  nickname: string;
  content: string;
  createdAt: string;
}

export interface MergeCheckResult {
  taskId: number;
  status: 'CLEAN' | 'MERGED_AND_VERIFIED' | 'MERGED_TEST_FAILED' | string;
  baseAdvanced: boolean;
  latestBaseCommit: string;
  mergedCommit: string;
  reverified: boolean;
  reverifyPassed: boolean;
  verificationReport: VerificationReport | null;
  conflictFiles: string[];
  message: string;
}

export interface CreatePrResult {
  taskId: number;
  taskBranch: string;
  baseBranch: string;
  commitHash: string;
  prUrl: string;
  prNumber: number | null;
  draft: boolean;
}

export interface PrMarkdownResult {
  taskId: number;
  suggestedTitle: string;
  suggestedCommitMessage: string;
  taskBranch: string;
  baseBranch: string;
  markdownBody: string;
}

export interface EvalDatasetInfoResult {
  datasetPath: string;
  caseCount: number;
  categoryCounts: Record<string, number>;
  sampleCaseIds: string[];
}

export interface EvalSummaryMetrics {
  totalCases: number;
  completedCases: number;
  fileHitTop5Count: number;
  fileHitTop5Rate: number;
  compilePassCount: number;
  compilePassRate: number;
  testPassCount: number;
  testPassRate: number;
  taskCompleteCount: number;
  taskCompletionRate: number;
  avgRepairRounds: number;
  avgTokens: number;
  totalTokens: number;
  avgDurationMs: number;
  totalDurationMs: number;
}

export interface EvalRunResult {
  id: number;
  name: string;
  datasetPath: string;
  experimentMode: string;
  experimentModeLabel: string;
  modelPreset: string;
  status: 'RUNNING' | 'COMPLETED' | 'FAILED' | string;
  totalCases: number;
  completedCases: number;
  summary: EvalSummaryMetrics | null;
  triggeredBy: number;
  triggeredByNickname: string;
  startedAt: string;
  finishedAt: string | null;
}

export interface EvalCaseItemResult {
  id: number;
  caseId: string;
  taskId: number | null;
  fileHitTop5: boolean;
  compilePassed: boolean;
  testsPassed: boolean;
  taskCompleted: boolean;
  repairRounds: number;
  totalTokens: number;
  durationMs: number;
  top5Files: string[];
  changedFiles: string[];
  errorMessage: string | null;
}

export interface EvalRunDetailResult {
  run: EvalRunResult;
  cases: EvalCaseItemResult[];
}

export interface ConflictErrorData {
  conflictFiles: string[];
  latestBaseCommit: string;
  baseBranch: string;
  taskId: number;
}

export interface DuplicateIssueTaskData {
  runningTaskId: number;
  ownerUserId: number;
  ownerNickname: string;
  status: string;
}
