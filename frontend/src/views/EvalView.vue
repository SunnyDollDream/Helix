<template>
  <div class="flex h-screen w-screen flex-col overflow-hidden bg-hx-canvas">
    <TopNavBar
      mode="eval"
      @open-activity="activityDrawerOpen = true"
      @open-users="usersDrawerOpen = true"
      @open-settings="settingsDrawerOpen = true"
    />

    <div class="flex-1 overflow-y-auto p-5">
      <div class="mx-auto max-w-[1440px] space-y-4">
        <!-- Top Row: Dataset Overview + Admin Experiment Launcher -->
        <div class="grid grid-cols-1 gap-4 lg:grid-cols-12">
          <!-- Dataset Summary Card -->
          <section class="rounded-xl border border-hx-border bg-hx-surface p-4 lg:col-span-5">
            <div class="flex items-center justify-between">
              <div class="flex items-center gap-2">
                <span class="flex h-7 w-7 items-center justify-center rounded-lg bg-hx-brand-soft text-hx-brand">
                  <HelixIcon name="book" :size="15" />
                </span>
                <h2 class="text-[14px] font-semibold text-hx-t1">开源基准评测数据集</h2>
              </div>
              <button
                type="button"
                class="flex h-7 w-7 items-center justify-center rounded-md border border-hx-border text-hx-t2 hover:border-hx-brand hover:text-hx-brand"
                title="刷新评测数据"
                @click="loadAll"
              >
                <HelixIcon name="refresh" :size="13" :spin="loading" />
              </button>
            </div>

            <div v-if="datasets.length === 0" class="py-6 text-center text-[12.5px] text-hx-t3">
              未发现评测数据集，请确认 benchmarks 目录挂载正常
            </div>
            <div v-else class="mt-3 space-y-3">
              <div
                v-for="ds in datasets"
                :key="ds.datasetPath"
                class="rounded-lg border border-hx-border bg-hx-subtle/60 p-3"
              >
                <div class="flex items-center justify-between">
                  <span class="font-mono text-[12.5px] font-semibold text-hx-t1">
                    {{ ds.datasetPath }}
                  </span>
                  <span class="tabular-nums rounded-full bg-hx-brand-soft px-2 py-0.5 text-[11px] font-semibold text-hx-brand">
                    {{ ds.caseCount }} 用例
                  </span>
                </div>
                <div class="mt-2 flex flex-wrap gap-1.5">
                  <span
                    v-for="(cnt, cat) in ds.categoryCounts"
                    :key="cat"
                    class="rounded border border-hx-border bg-hx-surface px-2 py-0.5 text-[11px] text-hx-t2"
                  >
                    {{ cat }} · {{ cnt }}
                  </span>
                </div>
              </div>
            </div>
          </section>

          <!-- Batch Experiment Launcher Card (Admin) -->
          <section class="rounded-xl border border-hx-border bg-hx-surface p-4 lg:col-span-7">
            <div class="flex items-center justify-between">
              <div class="flex items-center gap-2">
                <span class="flex h-7 w-7 items-center justify-center rounded-lg bg-hx-brand-soft text-hx-brand">
                  <HelixIcon name="play" :size="14" />
                </span>
                <h2 class="text-[14px] font-semibold text-hx-t1">发起对比实验与检索消融评测</h2>
              </div>
              <span
                v-if="!authStore.isAdmin"
                class="rounded bg-hx-subtle px-2 py-0.5 text-[11px] text-hx-t3"
              >
                仅管理员可发起批量评测
              </span>
            </div>

            <div class="mt-3 grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
              <div class="sm:col-span-2">
                <label class="mb-1 block text-[11.5px] font-medium text-hx-t2">实验模式 (9 组内置对比与消融)</label>
                <el-select v-model="launchForm.experimentMode" size="small" class="w-full">
                  <el-option-group label="核心对比实验 (Main Comparison)">
                    <el-option
                      v-for="m in mainModes"
                      :key="m.value"
                      :label="m.label"
                      :value="m.value"
                    />
                  </el-option-group>
                  <el-option-group label="检索与查询增强消融实验 (Ablation Study)">
                    <el-option
                      v-for="m in ablationModes"
                      :key="m.value"
                      :label="m.label"
                      :value="m.value"
                    />
                  </el-option-group>
                </el-select>
              </div>

              <div>
                <label class="mb-1 block text-[11.5px] font-medium text-hx-t2">模型档位</label>
                <el-select v-model="launchForm.modelPreset" size="small" class="w-full">
                  <el-option label="PRO (主力)" value="PRO" />
                  <el-option label="FLASH (轻量)" value="FLASH" />
                </el-select>
              </div>

              <div>
                <label class="mb-1 block text-[11.5px] font-medium text-hx-t2">最大用例数（留空全跑）</label>
                <el-input-number
                  v-model="launchForm.maxCases"
                  :min="1"
                  :max="100"
                  size="small"
                  controls-position="right"
                  placeholder="全部"
                  class="w-full"
                />
              </div>

              <div class="sm:col-span-2">
                <label class="mb-1 block text-[11.5px] font-medium text-hx-t2">自定义批次名称（可选）</label>
                <el-input
                  v-model="launchForm.name"
                  size="small"
                  placeholder="留空按模式与时间戳自动命名"
                />
              </div>

              <div>
                <label class="mb-1 block text-[11.5px] font-medium text-hx-t2">目标靶场仓库</label>
                <el-select
                  v-model="launchForm.repoId"
                  size="small"
                  clearable
                  placeholder="自动匹配 LOCAL_DEMO"
                  class="w-full"
                >
                  <el-option v-for="r in repoStore.repos" :key="r.id" :label="r.name" :value="r.id" />
                </el-select>
              </div>

              <div class="flex items-end">
                <button
                  type="button"
                  :disabled="!authStore.isAdmin || launching"
                  class="flex h-8 w-full items-center justify-center gap-1.5 rounded-md bg-hx-brand text-[12.5px] font-medium text-white transition-colors hover:bg-hx-brand-hover disabled:cursor-not-allowed disabled:opacity-50"
                  @click="handleLaunchRun"
                >
                  <HelixIcon :name="launching ? 'spinner' : 'play'" :size="13" :spin="launching" />
                  <span>{{ launching ? '启动中...' : '启动无人值守评测' }}</span>
                </button>
              </div>
            </div>
          </section>
        </div>

        <!-- ECharts Comparative Visualization Row -->
        <div class="grid grid-cols-1 gap-4 lg:grid-cols-12">
          <section class="rounded-xl border border-hx-border bg-hx-surface p-4 lg:col-span-7">
            <div class="mb-2 flex items-center justify-between">
              <div>
                <h3 class="text-[14px] font-semibold text-hx-t1">多实验核心质量指标横向对比 (%)</h3>
                <p class="text-[11.5px] text-hx-t3">
                  在下方批次列表中勾选 1~6 个实验批次即可实时叠加对比（Top-5 命中 / 编译 / 单测 / 完成率）
                </p>
              </div>
              <span class="tabular-nums rounded bg-hx-subtle px-2 py-0.5 text-[11px] text-hx-t2">
                已选 {{ comparedRuns.length }} 组
              </span>
            </div>
            <div ref="barChartEl" class="h-[310px] w-full" />
          </section>

          <section class="rounded-xl border border-hx-border bg-hx-surface p-4 lg:col-span-5">
            <div class="mb-2 flex items-center justify-between">
              <div>
                <h3 class="text-[14px] font-semibold text-hx-t1">综合能力维度雷达图</h3>
                <p class="text-[11.5px] text-hx-t3">
                  对比准确率维度与收敛效率（修复收敛分与成本效率）
                </p>
              </div>
            </div>
            <div ref="radarChartEl" class="h-[310px] w-full" />
          </section>
        </div>

        <!-- Eval Runs History Table & Export Controls -->
        <section class="rounded-xl border border-hx-border bg-hx-surface p-4">
          <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-hx-t1">评测批次历史与论文报表导出</h3>
              <span class="tabular-nums text-[12px] text-hx-t3">共 {{ runs.length }} 批次</span>
            </div>

            <div class="flex items-center gap-2">
              <button
                type="button"
                :disabled="!primaryRunId || exporting"
                class="flex h-8 items-center gap-1.5 rounded-md border border-hx-border bg-hx-subtle px-3 text-[12px] font-medium text-hx-t1 transition-colors hover:border-hx-brand hover:text-hx-brand disabled:opacity-50"
                @click="handleExport('csv')"
              >
                <HelixIcon name="download" :size="13" />
                <span>导出对比 CSV</span>
              </button>
              <button
                type="button"
                :disabled="!primaryRunId || exporting"
                class="flex h-8 items-center gap-1.5 rounded-md bg-hx-brand px-3 text-[12px] font-medium text-white transition-colors hover:bg-hx-brand-hover disabled:opacity-50"
                @click="handleExport('markdown')"
              >
                <HelixIcon name="download" :size="13" />
                <span>导出 Markdown 论文表格</span>
              </button>
            </div>
          </div>

          <el-table :data="runs" size="small" border highlight-current-row @row-click="handleSelectRun">
            <el-table-column width="48" align="center" label="对比">
              <template #default="{ row }">
                <input
                  type="checkbox"
                  :checked="compareIds.includes(row.id)"
                  class="h-3.5 w-3.5 cursor-pointer accent-[var(--hx-brand)]"
                  @click.stop
                  @change="toggleCompare(row.id)"
                />
              </template>
            </el-table-column>

            <el-table-column label="批次名称 / 模式" min-width="230">
              <template #default="{ row }">
                <div class="font-medium text-hx-t1">
                  #{{ row.id }} {{ row.name }}
                </div>
                <div class="text-[11px] text-hx-t3">{{ row.experimentModeLabel }}</div>
              </template>
            </el-table-column>

            <el-table-column label="状态 / 进度" width="130">
              <template #default="{ row }">
                <div class="flex items-center gap-1.5">
                  <span
                    class="rounded px-1.5 py-0.5 text-[10.5px] font-medium"
                    :class="
                      row.status === 'COMPLETED'
                        ? 'bg-[var(--hx-success-soft)] text-[var(--hx-success)]'
                        : row.status === 'FAILED'
                          ? 'bg-[var(--hx-danger-soft)] text-[var(--hx-danger)]'
                          : 'bg-hx-brand-soft text-hx-brand'
                    "
                  >
                    {{ row.status }}
                  </span>
                  <span class="tabular-nums text-[11px] text-hx-t2">
                    {{ row.completedCases }}/{{ row.totalCases }}
                  </span>
                </div>
              </template>
            </el-table-column>

            <el-table-column label="Top-5 命中" width="96" align="right">
              <template #default="{ row }">
                <span class="tabular-nums font-medium">
                  {{ formatPercent(row.summary?.fileHitTop5Rate) }}
                </span>
              </template>
            </el-table-column>

            <el-table-column label="编译通过" width="96" align="right">
              <template #default="{ row }">
                <span class="tabular-nums">{{ formatPercent(row.summary?.compilePassRate) }}</span>
              </template>
            </el-table-column>

            <el-table-column label="单测通过" width="96" align="right">
              <template #default="{ row }">
                <span class="tabular-nums font-semibold text-hx-brand">
                  {{ formatPercent(row.summary?.testPassRate) }}
                </span>
              </template>
            </el-table-column>

            <el-table-column label="完成率" width="90" align="right">
              <template #default="{ row }">
                <span class="tabular-nums">{{ formatPercent(row.summary?.taskCompletionRate) }}</span>
              </template>
            </el-table-column>

            <el-table-column label="均轮次" width="80" align="right">
              <template #default="{ row }">
                <span class="tabular-nums">{{ (row.summary?.avgRepairRounds ?? 0).toFixed(2) }}</span>
              </template>
            </el-table-column>

            <el-table-column label="均 Token" width="94" align="right">
              <template #default="{ row }">
                <span class="tabular-nums">{{ formatTokens(row.summary?.avgTokens) }}</span>
              </template>
            </el-table-column>

            <el-table-column label="均耗时" width="88" align="right">
              <template #default="{ row }">
                <span class="tabular-nums">{{ formatDuration(row.summary?.avgDurationMs) }}</span>
              </template>
            </el-table-column>
          </el-table>
        </section>

        <!-- Per-Case Breakdown Table -->
        <section v-if="activeRunDetail" class="rounded-xl border border-hx-border bg-hx-surface p-4">
          <div class="mb-3 flex items-center justify-between">
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-hx-t1">
                批次 #{{ activeRunDetail.run.id }} 逐用例执行明细
              </h3>
              <span class="rounded bg-hx-subtle px-2 py-0.5 text-[11px] text-hx-t2">
                {{ activeRunDetail.run.experimentModeLabel }}
              </span>
            </div>
            <span class="tabular-nums text-[12px] text-hx-t3">
              共 {{ activeRunDetail.cases.length }} 条用例
            </span>
          </div>

          <el-table :data="activeRunDetail.cases" size="small" border>
            <el-table-column prop="caseId" label="用例编号" width="120">
              <template #default="{ row }">
                <span class="font-mono font-medium text-hx-t1">{{ row.caseId }}</span>
              </template>
            </el-table-column>

            <el-table-column label="Top-5 命中" width="96" align="center">
              <template #default="{ row }">
                <HelixIcon
                  :name="row.fileHitTop5 ? 'check-circle' : 'x-circle'"
                  :size="15"
                  :class="row.fileHitTop5 ? 'text-[var(--hx-success)]' : 'text-[var(--hx-danger)]'"
                />
              </template>
            </el-table-column>

            <el-table-column label="编译通过" width="88" align="center">
              <template #default="{ row }">
                <HelixIcon
                  :name="row.compilePassed ? 'check-circle' : 'x-circle'"
                  :size="15"
                  :class="row.compilePassed ? 'text-[var(--hx-success)]' : 'text-[var(--hx-danger)]'"
                />
              </template>
            </el-table-column>

            <el-table-column label="单测通过" width="88" align="center">
              <template #default="{ row }">
                <HelixIcon
                  :name="row.testsPassed ? 'check-circle' : 'x-circle'"
                  :size="15"
                  :class="row.testsPassed ? 'text-[var(--hx-success)]' : 'text-[var(--hx-danger)]'"
                />
              </template>
            </el-table-column>

            <el-table-column label="任务完成" width="88" align="center">
              <template #default="{ row }">
                <HelixIcon
                  :name="row.taskCompleted ? 'check-circle' : 'x-circle'"
                  :size="15"
                  :class="row.taskCompleted ? 'text-[var(--hx-success)]' : 'text-[var(--hx-danger)]'"
                />
              </template>
            </el-table-column>

            <el-table-column label="修改文件" min-width="220">
              <template #default="{ row }">
                <div class="truncate font-mono text-[11.5px] text-hx-t2" :title="(row.changedFiles || []).join(', ')">
                  {{ (row.changedFiles || []).join(', ') || '-' }}
                </div>
                <div v-if="row.errorMessage" class="truncate text-[11px] text-[var(--hx-danger)]">
                  {{ row.errorMessage }}
                </div>
              </template>
            </el-table-column>

            <el-table-column label="轮次 / Token / 耗时" width="180" align="right">
              <template #default="{ row }">
                <span class="tabular-nums text-[11.5px] text-hx-t2">
                  R{{ row.repairRounds }} · {{ formatTokens(row.totalTokens) }} · {{ formatDuration(row.durationMs) }}
                </span>
              </template>
            </el-table-column>

            <el-table-column label="轨迹回放" width="100" align="center">
              <template #default="{ row }">
                <button
                  v-if="row.taskId"
                  type="button"
                  class="inline-flex items-center gap-1 rounded bg-hx-brand-soft px-2 py-0.5 text-[11.5px] font-medium text-hx-brand hover:opacity-80"
                  @click="jumpToTrace(row.taskId)"
                >
                  <span>#{{ row.taskId }}</span>
                </button>
                <span v-else class="text-hx-t3">-</span>
              </template>
            </el-table-column>
          </el-table>
        </section>
      </div>
    </div>

    <TeamActivityDrawer v-model="activityDrawerOpen" @select-task="jumpToTrace" />
    <UserAdminDrawer v-if="authStore.isAdmin" v-model="usersDrawerOpen" />
    <SettingsDrawer v-if="authStore.isAdmin" v-model="settingsDrawerOpen" />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import * as echarts from 'echarts';
import { ElMessage } from 'element-plus';
import { evalApi } from '@/api/endpoints';
import { useAuthStore } from '@/stores/auth';
import { useRepoStore } from '@/stores/repo';
import { useThemeStore } from '@/stores/theme';
import { formatDuration, formatPercent, formatTokens } from '@/utils/format';
import type {
  EvalDatasetInfoResult,
  EvalRunDetailResult,
  EvalRunResult
} from '@/types/api';
import TopNavBar from '@/components/layout/TopNavBar.vue';
import HelixIcon from '@/components/icons/HelixIcon.vue';
import TeamActivityDrawer from '@/components/drawers/TeamActivityDrawer.vue';
import UserAdminDrawer from '@/components/drawers/UserAdminDrawer.vue';
import SettingsDrawer from '@/components/drawers/SettingsDrawer.vue';

const router = useRouter();
const authStore = useAuthStore();
const repoStore = useRepoStore();
const themeStore = useThemeStore();

const activityDrawerOpen = ref(false);
const usersDrawerOpen = ref(false);
const settingsDrawerOpen = ref(false);

const loading = ref(false);
const launching = ref(false);
const exporting = ref(false);

const datasets = ref<EvalDatasetInfoResult[]>([]);
const runs = ref<EvalRunResult[]>([]);
const compareIds = ref<number[]>([]);
const activeRunDetail = ref<EvalRunDetailResult | null>(null);

const barChartEl = ref<HTMLElement | null>(null);
const radarChartEl = ref<HTMLElement | null>(null);
let barChart: echarts.ECharts | null = null;
let radarChart: echarts.ECharts | null = null;
let resizeObserver: ResizeObserver | null = null;
let pollTimer: ReturnType<typeof setInterval> | null = null;

const mainModes = [
  { value: 'OURS', label: 'Ours（Helix 完整多 Agent + 四维检索 + Code-HyDE + 词表）' },
  { value: 'BASELINE_SINGLE_AGENT', label: 'Baseline-2（单 Agent + 基础检索）' },
  { value: 'BASELINE_LLM', label: 'Baseline-1（单 LLM 直接修复）' }
];

const ablationModes = [
  { value: 'ABLATION_VECTOR_ONLY', label: '消融：纯向量语义检索 (R2)' },
  { value: 'ABLATION_SYMBOL_AST_ONLY', label: '消融：符号关键词 + AST 调用图 (R1+R3)' },
  { value: 'ABLATION_NO_GIT', label: '消融：去除 Git 共变与历史修复记忆 (R1+R2+R3)' },
  { value: 'ABLATION_RAW_FOUR_DIM', label: '消融：基础四维检索（无 Code-HyDE 与词表）' },
  { value: 'ABLATION_NO_HYDE', label: '消融：四维检索 + 自学习词表（无 Code-HyDE）' },
  { value: 'ABLATION_NO_GLOSSARY', label: '消融：四维检索 + Code-HyDE（无自学习词表）' }
];

const launchForm = reactive<{
  experimentMode: string;
  modelPreset: string;
  name: string;
  repoId: number | undefined;
  maxCases: number | undefined;
}>({
  experimentMode: 'OURS',
  modelPreset: 'PRO',
  name: '',
  repoId: undefined,
  maxCases: undefined
});

const comparedRuns = computed(() => {
  const selected = runs.value.filter((r) => compareIds.value.includes(r.id));
  if (selected.length > 0) return selected.slice(0, 6);
  return runs.value.slice(0, 3);
});

const primaryRunId = computed(
  () => activeRunDetail.value?.run.id ?? comparedRuns.value[0]?.id ?? null
);

const CHART_PALETTE = ['#165DFF', '#00B42A', '#14C9C9', '#FF7D00', '#722ED1', '#F53F3F'];

function renderCharts() {
  const isDark = themeStore.isDark;
  const textColor = isDark ? 'rgba(255,255,255,0.72)' : '#4E5969';
  const splitColor = isDark ? 'rgba(255,255,255,0.10)' : '#E5E6EB';
  const tooltipBg = isDark ? '#2A2A2B' : '#FFFFFF';
  const tooltipBorder = isDark ? '#48484B' : '#E5E6EB';
  const tooltipText = isDark ? 'rgba(255,255,255,0.9)' : '#1D2129';

  const list = comparedRuns.value;

  if (barChartEl.value) {
    if (!barChart) {
      barChart = echarts.init(barChartEl.value);
    }
    barChart.setOption(
      {
        color: CHART_PALETTE,
        backgroundColor: 'transparent',
        tooltip: {
          trigger: 'axis',
          axisPointer: { type: 'shadow' },
          backgroundColor: tooltipBg,
          borderColor: tooltipBorder,
          textStyle: { color: tooltipText, fontSize: 12 }
        },
        legend: {
          top: 0,
          textStyle: { color: textColor, fontSize: 11 }
        },
        grid: { left: 42, right: 16, top: 44, bottom: 28 },
        xAxis: {
          type: 'category',
          data: ['Top-5 文件命中率', '沙箱编译通过率', '单元测试通过率', '端到端完成率'],
          axisLine: { lineStyle: { color: splitColor } },
          axisLabel: { color: textColor, fontSize: 11 }
        },
        yAxis: {
          type: 'value',
          min: 0,
          max: 100,
          axisLabel: { color: textColor, formatter: '{value}%', fontSize: 11 },
          splitLine: { lineStyle: { color: splitColor, type: 'dashed' } }
        },
        series: list.map((run) => ({
          name: `#${run.id} ${run.experimentMode}`,
          type: 'bar',
          barMaxWidth: 26,
          itemStyle: { borderRadius: [4, 4, 0, 0] },
          data: [
            Number(((run.summary?.fileHitTop5Rate ?? 0) * 100).toFixed(1)),
            Number(((run.summary?.compilePassRate ?? 0) * 100).toFixed(1)),
            Number(((run.summary?.testPassRate ?? 0) * 100).toFixed(1)),
            Number(((run.summary?.taskCompletionRate ?? 0) * 100).toFixed(1))
          ]
        }))
      },
      true
    );
  }

  if (radarChartEl.value) {
    if (!radarChart) {
      radarChart = echarts.init(radarChartEl.value);
    }
    const maxAvgTok = Math.max(1000, ...list.map((r) => r.summary?.avgTokens ?? 0));
    radarChart.setOption(
      {
        color: CHART_PALETTE,
        backgroundColor: 'transparent',
        tooltip: {
          backgroundColor: tooltipBg,
          borderColor: tooltipBorder,
          textStyle: { color: tooltipText, fontSize: 12 }
        },
        legend: {
          bottom: 0,
          textStyle: { color: textColor, fontSize: 11 }
        },
        radar: {
          radius: '62%',
          center: ['50%', '45%'],
          indicator: [
            { name: 'Top-5 命中', max: 100 },
            { name: '编译通过', max: 100 },
            { name: '单测通过', max: 100 },
            { name: '端到端完成', max: 100 },
            { name: 'Token 效率', max: 100 }
          ],
          axisName: { color: textColor, fontSize: 11 },
          splitLine: { lineStyle: { color: splitColor } },
          axisLine: { lineStyle: { color: splitColor } },
          splitArea: { areaStyle: { color: ['transparent'] } }
        },
        series: [
          {
            type: 'radar',
            data: list.map((run) => {
              const tokEff = Math.max(
                10,
                Math.min(100, Math.round((1 - (run.summary?.avgTokens ?? 0) / (maxAvgTok * 1.25)) * 100))
              );
              return {
                name: `#${run.id} ${run.experimentMode}`,
                areaStyle: { opacity: 0.12 },
                value: [
                  Number(((run.summary?.fileHitTop5Rate ?? 0) * 100).toFixed(1)),
                  Number(((run.summary?.compilePassRate ?? 0) * 100).toFixed(1)),
                  Number(((run.summary?.testPassRate ?? 0) * 100).toFixed(1)),
                  Number(((run.summary?.taskCompletionRate ?? 0) * 100).toFixed(1)),
                  tokEff
                ]
              };
            })
          }
        ]
      },
      true
    );
  }
}

async function loadAll() {
  loading.value = true;
  try {
    const [dsList, runList] = await Promise.all([evalApi.listDatasets(), evalApi.listRuns()]);
    datasets.value = dsList;
    runs.value = runList;

    if (compareIds.value.length === 0 && runList.length > 0) {
      compareIds.value = runList.slice(0, 3).map((r) => r.id);
    }
    if (runList.length > 0) {
      const targetId = activeRunDetail.value?.run.id ?? runList[0].id;
      await selectRunDetail(targetId);
    }
    await nextTick();
    renderCharts();
    syncPolling();
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '加载评测数据失败');
  } finally {
    loading.value = false;
  }
}

async function selectRunDetail(runId: number) {
  try {
    activeRunDetail.value = await evalApi.getRunSummary(runId);
  } catch {
    // keep current
  }
}

function handleSelectRun(row: EvalRunResult) {
  selectRunDetail(row.id);
}

function toggleCompare(runId: number) {
  const idx = compareIds.value.indexOf(runId);
  if (idx >= 0) {
    compareIds.value.splice(idx, 1);
  } else {
    if (compareIds.value.length >= 6) {
      ElMessage.warning('最多同时勾选 6 个评测批次进行对比');
      return;
    }
    compareIds.value.push(runId);
  }
  renderCharts();
}

async function handleLaunchRun() {
  launching.value = true;
  try {
    const started = await evalApi.startRun({
      experimentMode: launchForm.experimentMode,
      modelPreset: launchForm.modelPreset,
      name: launchForm.name.trim() || undefined,
      repoId: launchForm.repoId ?? null,
      maxCases: launchForm.maxCases ?? null,
      datasetPath: datasets.value[0]?.datasetPath || 'java-maintenance-bench.json'
    });
    launchForm.name = '';
    ElMessage.success(`评测批次 #${started.id} 已启动，正在后台无人值守执行`);
    await loadAll();
    if (!compareIds.value.includes(started.id)) {
      compareIds.value.unshift(started.id);
    }
    await selectRunDetail(started.id);
    renderCharts();
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '启动评测失败');
  } finally {
    launching.value = false;
  }
}

async function handleExport(format: 'csv' | 'markdown') {
  if (!primaryRunId.value) return;
  exporting.value = true;
  try {
    const others = compareIds.value.filter((id) => id !== primaryRunId.value);
    const filename = await evalApi.exportRun(primaryRunId.value, format, others);
    ElMessage.success(`已导出 ${filename}`);
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '导出失败');
  } finally {
    exporting.value = false;
  }
}

function jumpToTrace(taskId: number) {
  router.push({ path: '/', query: { taskId: String(taskId) } });
}

function syncPolling() {
  const hasRunning = runs.value.some((r) => r.status === 'RUNNING');
  if (hasRunning && !pollTimer) {
    pollTimer = setInterval(() => {
      loadAll();
    }, 4500);
  } else if (!hasRunning && pollTimer) {
    clearInterval(pollTimer);
    pollTimer = null;
  }
}

watch(
  () => themeStore.isDark,
  () => {
    renderCharts();
  }
);

onMounted(async () => {
  await Promise.allSettled([authStore.fetchMe(), repoStore.fetchRepos(false), loadAll()]);

  resizeObserver = new ResizeObserver(() => {
    barChart?.resize();
    radarChart?.resize();
  });
  if (barChartEl.value) resizeObserver.observe(barChartEl.value);
  if (radarChartEl.value) resizeObserver.observe(radarChartEl.value);
});

onBeforeUnmount(() => {
  if (pollTimer) clearInterval(pollTimer);
  resizeObserver?.disconnect();
  barChart?.dispose();
  radarChart?.dispose();
});
</script>
