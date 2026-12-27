<template>
  <el-dialog
    :model-value="modelValue"
    title="手动发起维护任务"
    width="540px"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="space-y-3.5">
      <div>
        <label class="mb-1 block text-[12px] font-medium text-hx-t2">任务标题</label>
        <el-input
          v-model="form.title"
          maxlength="255"
          placeholder="如：修复优惠券超额抵扣导致实付金额为负的边界缺陷"
        />
      </div>

      <div class="grid grid-cols-3 gap-3">
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">任务类型</label>
          <el-select v-model="form.taskType" class="w-full">
            <el-option label="自动修复 (AUTO_REPAIR)" value="AUTO_REPAIR" />
            <el-option label="仅定位根因 (DIAGNOSE_ONLY)" value="DIAGNOSE_ONLY" />
            <el-option label="单测补充 (TEST_GEN)" value="TEST_GEN" />
          </el-select>
        </div>

        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">模型档位</label>
          <el-select v-model="form.modelPreset" class="w-full">
            <el-option label="PRO（高精度主力）" value="PRO" />
            <el-option label="FLASH（快速轻量）" value="FLASH" />
          </el-select>
        </div>

        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">最大修复轮次</label>
          <el-input-number v-model="form.maxRepairRounds" :min="1" :max="6" class="w-full" />
        </div>
      </div>

      <div>
        <label class="mb-1 block text-[12px] font-medium text-hx-t2">故障现象或维护需求描述</label>
        <el-input
          v-model="form.description"
          type="textarea"
          :rows="5"
          placeholder="描述报错现象、复现路径、预期行为或涉及的业务模块..."
        />
      </div>

      <div class="flex items-center justify-between rounded-lg border border-hx-border bg-hx-subtle px-3 py-2.5">
        <div>
          <div class="text-[12.5px] font-medium text-hx-t1">强制开启修改前人工确认</div>
          <div class="text-[11px] text-hx-t3">
            开启后无论风险评级高低，方案规划完成后都将挂起等待人工审批
          </div>
        </div>
        <el-switch v-model="form.requireApproval" />
      </div>
    </div>

    <template #footer>
      <div class="flex justify-end gap-2">
        <el-button @click="emit('update:modelValue', false)">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">
          发起任务
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { useTaskStore } from '@/stores/task';

const props = defineProps<{
  modelValue: boolean;
  repoId: number | null;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void;
  (e: 'created', taskId: number): void;
}>();

const taskStore = useTaskStore();
const submitting = ref(false);

const form = reactive({
  title: '',
  taskType: 'AUTO_REPAIR',
  modelPreset: 'PRO',
  maxRepairRounds: 3,
  description: '',
  requireApproval: false
});

async function handleSubmit() {
  if (!props.repoId) {
    ElMessage.warning('请先选择目标代码仓库');
    return;
  }
  if (!form.title.trim() || !form.description.trim()) {
    ElMessage.warning('请填写任务标题与详细描述');
    return;
  }
  submitting.value = true;
  try {
    const created = await taskStore.createTask({
      repoId: props.repoId,
      title: form.title.trim(),
      taskType: form.taskType,
      description: form.description.trim(),
      modelPreset: form.modelPreset,
      requireApproval: form.requireApproval,
      maxRepairRounds: form.maxRepairRounds
    });
    emit('update:modelValue', false);
    emit('created', created.id);
    form.title = '';
    form.description = '';
    form.requireApproval = false;
    ElMessage.success(`任务 #${created.id} 已创建并开始执行`);
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '发起任务失败');
  } finally {
    submitting.value = false;
  }
}
</script>
