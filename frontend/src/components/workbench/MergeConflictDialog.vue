<template>
  <el-dialog
    :model-value="modelValue"
    title="检测到多分支基线合并冲突"
    width="540px"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-if="conflict" class="space-y-4">
      <div
        class="flex items-start gap-2.5 rounded-lg border border-[var(--hx-warning)]/40 bg-[var(--hx-warning-soft)] p-3.5 text-[12.5px] leading-relaxed text-hx-t1"
      >
        <HelixIcon name="conflict" :size="18" class="mt-0.5 text-[var(--hx-warning)]" />
        <div>
          <div class="font-semibold">
            当前任务分支与远端基线 <span class="font-mono">{{ conflict.baseBranch }}</span> 存在
            {{ conflict.conflictFiles.length }} 个文件冲突
          </div>
          <div class="mt-1 text-[12px] text-hx-t2">
            最新基线提交：<span class="font-mono">{{ conflict.latestBaseCommit?.slice(0, 10) || '-' }}</span>。系统已自动中止冲突合并并保留原任务补丁成果。
          </div>
        </div>
      </div>

      <div>
        <div class="mb-1.5 text-[12px] font-medium text-hx-t2">冲突文件清单</div>
        <div class="max-h-40 space-y-1 overflow-y-auto rounded-lg border border-hx-border bg-hx-subtle p-2.5">
          <div
            v-for="file in conflict.conflictFiles"
            :key="file"
            class="flex items-center gap-2 font-mono text-[12px] text-[var(--hx-danger)]"
          >
            <HelixIcon name="file-java" :size="13" />
            <span class="truncate">{{ file }}</span>
          </div>
        </div>
      </div>

      <div class="grid grid-cols-1 gap-2.5">
        <button
          type="button"
          :disabled="resolving || pushingDraft"
          class="flex items-start gap-3 rounded-lg border border-hx-brand bg-hx-brand-soft/60 p-3.5 text-left transition-colors hover:bg-hx-brand-soft disabled:opacity-60"
          @click="handleAiResolve"
        >
          <span
            class="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-hx-brand text-white"
          >
            <HelixIcon :name="resolving ? 'spinner' : 'spark'" :size="16" :spin="resolving" />
          </span>
          <div>
            <div class="text-[13px] font-semibold text-hx-brand">
              推荐：一键发起 AI 智能冲突消解任务 (CONFLICT_RESOLVE)
            </div>
            <div class="mt-0.5 text-[12px] leading-relaxed text-hx-t2">
              保留当前补丁，基于最新基线自动创建关联子任务，提取双边 Commit 意图并走完整多 Agent 消解、高风险人工审批、语法快检与双边全量回归单测。
            </div>
          </div>
        </button>

        <button
          type="button"
          :disabled="resolving || pushingDraft"
          class="flex items-start gap-3 rounded-lg border border-hx-border bg-hx-subtle p-3.5 text-left transition-colors hover:border-hx-border-strong disabled:opacity-60"
          @click="handleDraftPr"
        >
          <span
            class="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-hx-border bg-hx-surface text-hx-t2"
          >
            <HelixIcon :name="pushingDraft ? 'spinner' : 'git-pr'" :size="16" :spin="pushingDraft" />
          </span>
          <div>
            <div class="text-[13px] font-semibold text-hx-t1">
              直接推送任务分支并创建 Draft PR（人工解决）
            </div>
            <div class="mt-0.5 text-[12px] leading-relaxed text-hx-t3">
              跳过基线合并，将当前独立分支推送到远端并创建草稿 PR，后续在 GitHub 或本地 IDE 手动解决冲突。
            </div>
          </div>
        </button>
      </div>
    </div>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">稍后处理</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref } from 'vue';
import { ElMessage } from 'element-plus';
import { useTaskStore } from '@/stores/task';
import type { ConflictErrorData } from '@/types/api';
import HelixIcon from '@/components/icons/HelixIcon.vue';

const props = defineProps<{
  modelValue: boolean;
  conflict: ConflictErrorData | null;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void;
  (e: 'resolved-task-created', childTaskId: number): void;
  (e: 'draft-pr-created', prUrl: string): void;
}>();

const taskStore = useTaskStore();
const resolving = ref(false);
const pushingDraft = ref(false);

async function handleAiResolve() {
  if (!props.conflict) return;
  resolving.value = true;
  try {
    const child = await taskStore.resolveConflict(props.conflict.taskId);
    emit('update:modelValue', false);
    emit('resolved-task-created', child.id);
    ElMessage.success(`已创建 AI 智能冲突消解子任务 #${child.id}，正在执行`);
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '发起冲突消解任务失败');
  } finally {
    resolving.value = false;
  }
}

async function handleDraftPr() {
  if (!props.conflict) return;
  pushingDraft.value = true;
  try {
    const res = await taskStore.createPr(props.conflict.taskId, {
      draft: true,
      allowConflictDraft: true
    });
    emit('update:modelValue', false);
    emit('draft-pr-created', res.prUrl);
    ElMessage.success(`已推送分支并创建 Draft PR #${res.prNumber || ''}`);
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '创建 Draft PR 失败');
  } finally {
    pushingDraft.value = false;
  }
}
</script>
