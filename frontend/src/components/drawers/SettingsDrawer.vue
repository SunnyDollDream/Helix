<template>
  <el-drawer
    :model-value="modelValue"
    title="系统运行配置与凭证管理"
    size="500px"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-loading="teamStore.loadingSettings" class="space-y-5">
      <!-- Active Model Endpoints (Read-only Info) -->
      <div
        v-if="teamStore.settings"
        class="rounded-lg border border-hx-border bg-hx-subtle p-3.5 text-[12px]"
      >
        <div class="mb-2 font-medium text-hx-t1">当前后端模型配置（环境变量注入）</div>
        <div class="grid grid-cols-1 gap-1.5 font-mono text-hx-t2">
          <div class="flex justify-between">
            <span class="text-hx-t3">PRO 主力模型</span>
            <span>{{ teamStore.settings.modelPro }}</span>
          </div>
          <div class="flex justify-between">
            <span class="text-hx-t3">FLASH 快速模型</span>
            <span>{{ teamStore.settings.modelFlash }}</span>
          </div>
          <div class="flex justify-between">
            <span class="text-hx-t3">向量嵌入模型</span>
            <span>{{ teamStore.settings.embeddingModel }}</span>
          </div>
        </div>
      </div>

      <div class="space-y-3.5">
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">默认任务模型档位</label>
          <el-select v-model="form.defaultModelPreset" class="w-full">
            <el-option label="PRO — 主力高精度模型" value="PRO" />
            <el-option label="FLASH — 轻量高性价比模型" value="FLASH" />
          </el-select>
        </div>

        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">最大自动修复轮次</label>
            <el-input-number v-model="form.defaultMaxRepairRounds" :min="1" :max="10" class="w-full" />
          </div>
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">单任务 LLM 调用熔断上限</label>
            <el-input-number v-model="form.maxLlmCallsPerTask" :min="5" :max="100" class="w-full" />
          </div>
        </div>

        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">高风险变更文件数阈值</label>
            <el-input-number v-model="form.riskFileThreshold" :min="1" :max="50" class="w-full" />
          </div>
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">共变遗漏预警置信度</label>
            <el-input-number
              v-model="form.riskCochangeConfidence"
              :min="0.1"
              :max="1"
              :step="0.05"
              :precision="2"
              class="w-full"
            />
          </div>
        </div>

        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">新成员默认每日 Token 限额</label>
            <el-input-number
              v-model="form.defaultDailyTokenLimit"
              :min="10000"
              :step="50000"
              class="w-full"
            />
          </div>
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">Git 演进历史扫描上限</label>
            <el-input-number
              v-model="form.gitHistoryScanLimit"
              :min="20"
              :max="2000"
              :step="50"
              class="w-full"
            />
          </div>
        </div>

        <div class="border-t border-hx-border pt-3">
          <div class="mb-1 flex items-center justify-between">
            <label class="text-[12px] font-medium text-hx-t2">GitHub Personal Access Token (AES-GCM 加密存储)</label>
            <span
              class="rounded px-1.5 py-0.5 text-[10px] font-medium"
              :class="
                teamStore.settings?.githubPatConfigured
                  ? 'bg-[var(--hx-success-soft)] text-[var(--hx-success)]'
                  : 'bg-hx-subtle text-hx-t3'
              "
            >
              {{ teamStore.settings?.githubPatConfigured ? '已配置 ' + teamStore.settings.githubPatMasked : '未配置' }}
            </span>
          </div>
          <el-input
            v-model="githubPatInput"
            type="password"
            show-password
            placeholder="留空保持不变；输入新 PAT 以更新"
          />
        </div>
      </div>

      <div class="flex justify-end gap-2 border-t border-hx-border pt-4">
        <el-button @click="emit('update:modelValue', false)">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">保存配置</el-button>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { useTeamStore } from '@/stores/team';

const props = defineProps<{
  modelValue: boolean;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void;
}>();

const teamStore = useTeamStore();
const saving = ref(false);
const githubPatInput = ref('');

const form = reactive({
  defaultModelPreset: 'PRO',
  defaultMaxRepairRounds: 3,
  maxLlmCallsPerTask: 25,
  riskFileThreshold: 3,
  riskCochangeConfidence: 0.5,
  defaultDailyTokenLimit: 200000,
  gitHistoryScanLimit: 300
});

watch(
  () => props.modelValue,
  async (open) => {
    if (open) {
      const s = await teamStore.fetchSettings();
      form.defaultModelPreset = s.defaultModelPreset;
      form.defaultMaxRepairRounds = s.defaultMaxRepairRounds;
      form.maxLlmCallsPerTask = s.maxLlmCallsPerTask;
      form.riskFileThreshold = s.riskFileThreshold;
      form.riskCochangeConfidence = s.riskCochangeConfidence;
      form.defaultDailyTokenLimit = s.defaultDailyTokenLimit;
      form.gitHistoryScanLimit = s.gitHistoryScanLimit;
      githubPatInput.value = '';
    }
  }
);

async function handleSave() {
  saving.value = true;
  try {
    await teamStore.updateSettings({
      ...form,
      githubPat: githubPatInput.value.trim() ? githubPatInput.value.trim() : null
    });
    githubPatInput.value = '';
    ElMessage.success('系统配置已保存并立即生效');
    emit('update:modelValue', false);
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '保存配置失败');
  } finally {
    saving.value = false;
  }
}
</script>
