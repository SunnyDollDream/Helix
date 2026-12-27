<template>
  <main class="flex min-w-0 flex-1 flex-col bg-hx-canvas">
    <!-- Empty State when no task AND no file selected -->
    <div
      v-if="!taskStore.currentTask && !activeFile"
      class="flex flex-1 flex-col items-center justify-center px-6 text-center"
    >
      <div class="mb-4 flex h-14 w-14 items-center justify-center rounded-2xl border border-hx-border bg-hx-surface shadow-sm">
        <HelixLogo :size="30" />
      </div>
      <h2 class="text-[16px] font-semibold text-hx-t1">
        {{ repoStore.currentRepo ? `已就绪 · ${repoStore.currentRepo.name}` : '欢迎使用 Helix 协作工作台' }}
      </h2>
      <p class="mt-1.5 max-w-[440px] text-[13px] leading-relaxed text-hx-t3">
        {{
          repoStore.currentRepo
            ? '从左侧选择 Issue 一键触发多 Agent 根因定位与自动修复，或选择历史任务回放执行轨迹与 Side-by-Side Diff。'
            : '请先导入内置演示靶场（LOCAL_DEMO）或任意 GitHub Java Maven 仓库开始体验。'
        }}
      </p>
      <div class="mt-5 flex items-center gap-2.5">
        <button
          v-if="!repoStore.currentRepo && authStore.isAdmin"
          type="button"
          class="flex h-9 items-center gap-1.5 rounded-md bg-hx-brand px-4 text-[13px] font-medium text-white transition-colors hover:bg-hx-brand-hover"
          @click="emit('quick-import-demo')"
        >
          <HelixIcon name="import" :size="15" />
          <span>一键导入内置演示靶场</span>
        </button>
        <button
          v-if="repoStore.currentRepo"
          type="button"
          class="flex h-9 items-center gap-1.5 rounded-md bg-hx-brand px-4 text-[13px] font-medium text-white transition-colors hover:bg-hx-brand-hover"
          @click="emit('open-create-task')"
        >
          <HelixIcon name="plus" :size="15" />
          <span>手动发起维护任务</span>
        </button>
      </div>
    </div>

    <!-- Active Stage Header + Switcher -->
    <template v-else>
      <div
        class="flex shrink-0 items-center justify-between gap-3 border-b border-hx-border bg-hx-surface px-4 py-2.5"
      >
        <div class="flex min-w-0 items-center gap-2.5">
          <template v-if="taskStore.currentTask">
            <span class="tabular-nums font-mono text-[12px] font-semibold text-hx-brand">
              #{{ taskStore.currentTask.id }}
            </span>
            <h2 class="truncate text-[14px] font-semibold text-hx-t1">
              {{ taskStore.currentTask.title }}
            </h2>
            <span
              class="hidden items-center gap-1 rounded border border-hx-border bg-hx-subtle px-2 py-0.5 font-mono text-[11px] text-hx-t2 xl:inline-flex"
            >
              <HelixIcon name="branch" :size="11" />
              <span>{{ taskStore.currentTask.taskBranch }}</span>
            </span>
          </template>
          <template v-else>
            <HelixIcon name="file-java" :size="15" class="text-hx-brand" />
            <span class="truncate font-mono text-[13px] font-medium text-hx-t1">{{ activeFile }}</span>
          </template>
        </div>

        <div class="flex shrink-0 items-center gap-2">
          <!-- Stage Switcher -->
          <div class="flex rounded-lg border border-hx-border bg-hx-subtle p-0.5 text-[12px]">
            <button
              type="button"
              class="flex items-center gap-1.5 rounded-md px-3 py-1 font-medium transition-colors"
              :class="
                stageMode === 'timeline'
                  ? 'bg-hx-surface text-hx-brand shadow-sm'
                  : 'text-hx-t2 hover:text-hx-t1'
              "
              @click="emit('update:stageMode', 'timeline')"
            >
              <HelixIcon name="activity" :size="13" />
              <span>协作时间线</span>
            </button>
            <button
              type="button"
              class="flex items-center gap-1.5 rounded-md px-3 py-1 font-medium transition-colors"
              :class="
                stageMode === 'diff'
                  ? 'bg-hx-surface text-hx-brand shadow-sm'
                  : 'text-hx-t2 hover:text-hx-t1'
              "
              @click="emit('update:stageMode', 'diff')"
            >
              <HelixIcon name="diff" :size="13" />
              <span>代码与 Diff</span>
              <span
                v-if="taskStore.changedFiles.length > 0"
                class="tabular-nums rounded-full bg-hx-brand-soft px-1.5 text-[10.5px] font-semibold text-hx-brand"
              >
                {{ taskStore.changedFiles.length }}
              </span>
            </button>
          </div>

          <!-- Cancel Running Task -->
          <button
            v-if="canCancel"
            type="button"
            :disabled="cancelling"
            class="flex h-7 items-center gap-1 rounded-md border border-[var(--hx-danger)]/40 bg-[var(--hx-danger-soft)] px-2.5 text-[12px] font-medium text-[var(--hx-danger)] transition-opacity hover:opacity-85 disabled:opacity-50"
            @click="handleCancelTask"
          >
            <HelixIcon name="stop" :size="11" />
            <span>取消</span>
          </button>
        </div>
      </div>

      <!-- Stage Content -->
      <div class="min-h-0 flex-1">
        <AgentTimelinePanel
          v-if="stageMode === 'timeline'"
          @inspect-evidence="(fp, line) => emit('inspect-evidence', fp, line)"
        />
        <MonacoCodeDiffPanel
          v-else
          :active-file="activeFile"
          :reveal-line="revealLine"
          @update:active-file="emit('update:activeFile', $event)"
        />
      </div>
    </template>
  </main>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { useAuthStore } from '@/stores/auth';
import { useRepoStore } from '@/stores/repo';
import { useTaskStore } from '@/stores/task';
import { isTerminalStatus } from '@/utils/format';
import HelixLogo from '@/components/icons/HelixLogo.vue';
import HelixIcon from '@/components/icons/HelixIcon.vue';
import AgentTimelinePanel from './AgentTimelinePanel.vue';
import MonacoCodeDiffPanel from './MonacoCodeDiffPanel.vue';

defineProps<{
  stageMode: 'timeline' | 'diff';
  activeFile: string;
  revealLine: number;
}>();

const emit = defineEmits<{
  (e: 'update:stageMode', mode: 'timeline' | 'diff'): void;
  (e: 'update:activeFile', path: string): void;
  (e: 'inspect-evidence', filePath: string, startLine: number): void;
  (e: 'quick-import-demo'): void;
  (e: 'open-create-task'): void;
}>();

const authStore = useAuthStore();
const repoStore = useRepoStore();
const taskStore = useTaskStore();
const cancelling = ref(false);

const canCancel = computed(() => {
  const t = taskStore.currentTask;
  if (!t || isTerminalStatus(t.status)) return false;
  return authStore.isAdmin || authStore.user?.id === t.createdBy;
});

async function handleCancelTask() {
  const t = taskStore.currentTask;
  if (!t) return;
  try {
    await ElMessageBox.confirm(`确认中止维护任务 #${t.id}？正在运行的沙箱容器将被立即回收。`, '取消任务', {
      type: 'warning',
      confirmButtonText: '确认取消',
      cancelButtonText: '继续运行'
    });
    cancelling.value = true;
    await taskStore.cancelTask(t.id);
    ElMessage.success(`任务 #${t.id} 已取消`);
  } catch (err: unknown) {
    if (err !== 'cancel' && err instanceof Error) {
      ElMessage.error(err.message);
    }
  } finally {
    cancelling.value = false;
  }
}
</script>
