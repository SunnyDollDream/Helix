<template>
  <el-drawer
    :model-value="modelValue"
    title="团队动态与 Token 用量"
    size="560px"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="mb-4 flex rounded-lg border border-hx-border bg-hx-subtle p-1">
      <button
        type="button"
        class="flex-1 rounded-md py-1.5 text-[13px] font-medium transition-colors"
        :class="
          activeTab === 'activities'
            ? 'bg-hx-surface text-hx-brand shadow-sm'
            : 'text-hx-t2 hover:text-hx-t1'
        "
        @click="activeTab = 'activities'"
      >
        操作动态时间线
      </button>
      <button
        type="button"
        class="flex-1 rounded-md py-1.5 text-[13px] font-medium transition-colors"
        :class="
          activeTab === 'usage'
            ? 'bg-hx-surface text-hx-brand shadow-sm'
            : 'text-hx-t2 hover:text-hx-t1'
        "
        @click="activeTab = 'usage'"
      >
        成员 Token 用量
      </button>
    </div>

    <!-- Tab 1: Activity Timeline -->
    <div v-if="activeTab === 'activities'" class="space-y-3">
      <div class="flex flex-wrap items-center gap-2">
        <el-select
          v-model="filterUserId"
          placeholder="全部成员"
          clearable
          size="small"
          class="w-[140px]"
          @change="reloadActivities"
        >
          <el-option
            v-for="m in teamStore.usageStats"
            :key="m.userId"
            :label="m.nickname"
            :value="m.userId"
          />
        </el-select>

        <el-select
          v-model="filterRepoId"
          placeholder="全部仓库"
          clearable
          size="small"
          class="w-[160px]"
          @change="reloadActivities"
        >
          <el-option v-for="r in repoStore.repos" :key="r.id" :label="r.name" :value="r.id" />
        </el-select>

        <el-input
          v-model="filterActionType"
          placeholder="动作类型筛选"
          clearable
          size="small"
          class="w-[130px]"
          @change="reloadActivities"
        />

        <button
          type="button"
          class="flex h-7 w-7 items-center justify-center rounded-md border border-hx-border text-hx-t2 hover:border-hx-brand hover:text-hx-brand"
          title="刷新动态"
          @click="reloadActivities"
        >
          <HelixIcon name="refresh" :size="13" :spin="teamStore.loadingActivities" />
        </button>
      </div>

      <div v-if="teamStore.activities.length === 0" class="py-12 text-center text-[13px] text-hx-t3">
        暂无匹配的团队动态记录
      </div>

      <div v-else class="space-y-2">
        <div
          v-for="item in teamStore.activities"
          :key="item.id"
          class="rounded-lg border border-hx-border bg-hx-subtle/60 p-3 transition-colors hover:border-hx-border-strong"
        >
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2">
              <span
                class="flex h-5 w-5 items-center justify-center rounded-full bg-hx-brand-soft text-[11px] font-semibold text-hx-brand"
              >
                {{ (item.nickname || 'U').slice(0, 1).toUpperCase() }}
              </span>
              <span class="text-[13px] font-medium text-hx-t1">{{ item.nickname }}</span>
              <span class="rounded bg-hx-surface px-1.5 py-0.5 font-mono text-[10px] text-hx-t3 border border-hx-border">
                {{ item.actionType }}
              </span>
            </div>
            <span class="tabular-nums text-[11px] text-hx-t3">
              {{ formatShortTime(item.createdAt) }}
            </span>
          </div>
          <p class="mt-1.5 text-[12.5px] leading-relaxed text-hx-t2">{{ item.summary }}</p>
          <div v-if="item.taskId" class="mt-2 flex items-center gap-2">
            <button
              type="button"
              class="inline-flex items-center gap-1 rounded bg-hx-brand-soft px-2 py-0.5 text-[11px] font-medium text-hx-brand hover:opacity-80"
              @click="jumpToTask(item.taskId!)"
            >
              <HelixIcon name="task" :size="11" />
              <span>查看任务 #{{ item.taskId }}</span>
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- Tab 2: Member Token Usage -->
    <div v-else class="space-y-3">
      <div class="flex items-center justify-between">
        <span class="text-[12px] text-hx-t3">按成员实时统计今日已结算 Token 与历史累计消耗</span>
        <button
          type="button"
          class="flex items-center gap-1 rounded-md border border-hx-border px-2 py-1 text-[12px] text-hx-t2 hover:border-hx-brand hover:text-hx-brand"
          @click="teamStore.fetchUsageStats()"
        >
          <HelixIcon name="refresh" :size="12" :spin="teamStore.loadingUsage" />
          <span>刷新</span>
        </button>
      </div>

      <div class="space-y-2.5">
        <div
          v-for="stat in teamStore.usageStats"
          :key="stat.userId"
          class="rounded-lg border border-hx-border bg-hx-subtle/60 p-3.5"
        >
          <div class="flex items-center justify-between">
            <div class="flex items-center gap-2">
              <span
                class="flex h-6 w-6 items-center justify-center rounded-full bg-hx-brand text-[11px] font-semibold text-white"
              >
                {{ stat.nickname.slice(0, 1).toUpperCase() }}
              </span>
              <div>
                <div class="flex items-center gap-1.5">
                  <span class="text-[13px] font-medium text-hx-t1">{{ stat.nickname }}</span>
                  <span class="text-[11px] text-hx-t3">@{{ stat.username }}</span>
                  <span
                    v-if="stat.role === 'ADMIN'"
                    class="rounded bg-hx-brand-soft px-1 py-0.5 text-[10px] font-medium text-hx-brand"
                  >
                    ADMIN
                  </span>
                </div>
              </div>
            </div>
            <div class="text-right tabular-nums">
              <div class="text-[12px] font-semibold text-hx-t1">
                累计 {{ formatTokens(stat.totalUsedTokens) }}
              </div>
              <div class="text-[11px] text-hx-t3">
                {{ stat.completedTaskCount }} / {{ stat.totalTaskCount }} 任务完成
              </div>
            </div>
          </div>

          <div class="mt-3">
            <div class="mb-1 flex items-center justify-between text-[11px]">
              <span class="text-hx-t3">今日有效窗口消耗</span>
              <span class="tabular-nums font-medium text-hx-t2">
                {{ formatTokens(stat.todayUsedTokens) }} /
                {{ stat.role === 'ADMIN' || stat.dailyTokenLimit <= 0 ? '不限' : formatTokens(stat.dailyTokenLimit) }}
              </span>
            </div>
            <div class="h-1.5 w-full overflow-hidden rounded-full bg-hx-hover">
              <div
                class="h-full rounded-full transition-all"
                :class="
                  stat.role !== 'ADMIN' && stat.dailyTokenLimit > 0 && stat.todayUsedTokens >= stat.dailyTokenLimit
                    ? 'bg-[var(--hx-danger)]'
                    : 'bg-hx-brand'
                "
                :style="{ width: `${calcPercent(stat)}%` }"
              />
            </div>
          </div>
        </div>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue';
import { useTeamStore } from '@/stores/team';
import { useRepoStore } from '@/stores/repo';
import { formatShortTime, formatTokens } from '@/utils/format';
import type { MemberUsageStatResult } from '@/types/api';
import HelixIcon from '@/components/icons/HelixIcon.vue';

const props = defineProps<{
  modelValue: boolean;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void;
  (e: 'select-task', taskId: number): void;
}>();

const teamStore = useTeamStore();
const repoStore = useRepoStore();

const activeTab = ref<'activities' | 'usage'>('activities');
const filterUserId = ref<number | undefined>(undefined);
const filterRepoId = ref<number | undefined>(undefined);
const filterActionType = ref<string>('');

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      reloadActivities();
      teamStore.fetchUsageStats();
    }
  }
);

function reloadActivities() {
  teamStore.fetchActivities({
    userId: filterUserId.value,
    repoId: filterRepoId.value,
    actionType: filterActionType.value.trim() || undefined,
    limit: 80
  });
}

function calcPercent(stat: MemberUsageStatResult): number {
  if (stat.role === 'ADMIN' || stat.dailyTokenLimit <= 0) {
    return stat.todayUsedTokens > 0 ? 15 : 0;
  }
  return Math.min(100, Math.round((stat.todayUsedTokens / stat.dailyTokenLimit) * 100));
}

function jumpToTask(taskId: number) {
  emit('update:modelValue', false);
  emit('select-task', taskId);
}
</script>
