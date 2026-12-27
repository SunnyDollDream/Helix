<template>
  <el-drawer
    :model-value="modelValue"
    title="团队成员与每日 Token 配额管理"
    size="720px"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="mb-4 flex items-center justify-between">
      <p class="text-[12.5px] text-hx-t3">
        系统关闭公开注册，仅管理员可创建协作者账号、调整每日 Token 上限及一键重置今日配额。
      </p>
      <el-button type="primary" size="small" @click="createVisible = true">
        <span class="flex items-center gap-1">
          <HelixIcon name="plus" :size="13" />
          <span>新建协作者</span>
        </span>
      </el-button>
    </div>

    <el-table :data="teamStore.users" v-loading="teamStore.loadingUsers" size="small" border>
      <el-table-column label="成员" min-width="150">
        <template #default="{ row }">
          <div class="flex items-center gap-2">
            <span class="font-medium text-hx-t1">{{ row.nickname }}</span>
            <span class="text-[11px] text-hx-t3">@{{ row.username }}</span>
            <span
              v-if="row.role === 'ADMIN'"
              class="rounded bg-hx-brand-soft px-1 py-0.5 text-[10px] font-medium text-hx-brand"
            >
              ADMIN
            </span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="今日 Token 用量 / 上限" min-width="170">
        <template #default="{ row }">
          <div class="tabular-nums text-[12px]">
            <span :class="row.quotaExceeded ? 'font-semibold text-[var(--hx-danger)]' : 'text-hx-t1'">
              {{ formatTokens(row.todayUsedTokens) }}
            </span>
            <span class="mx-1 text-hx-t3">/</span>
            <span class="text-hx-t2">
              {{ row.role === 'ADMIN' || row.dailyTokenLimit <= 0 ? '不限' : formatTokens(row.dailyTokenLimit) }}
            </span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="状态" width="84" align="center">
        <template #default="{ row }">
          <el-switch
            :model-value="row.enabled"
            size="small"
            :disabled="row.id === authStore.user?.id"
            @change="(val: string | number | boolean) => handleToggleStatus(row, Boolean(val))"
          />
        </template>
      </el-table-column>

      <el-table-column label="操作" width="220" fixed="right">
        <template #default="{ row }">
          <div class="flex items-center gap-2 text-[12px]">
            <button
              type="button"
              class="text-hx-brand hover:underline"
              @click="openQuotaDialog(row)"
            >
              调整上限
            </button>
            <button
              type="button"
              class="text-[var(--hx-success)] hover:underline"
              @click="handleResetQuota(row)"
            >
              重置今日
            </button>
            <button
              type="button"
              class="text-hx-t2 hover:text-hx-t1 hover:underline"
              @click="openResetPwd(row)"
            >
              重置密码
            </button>
          </div>
        </template>
      </el-table-column>
    </el-table>

    <!-- Create User Dialog -->
    <el-dialog v-model="createVisible" title="新建团队协作者账号" width="440px" append-to-body>
      <div class="space-y-3">
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">登录用户名</label>
            <el-input v-model="createForm.username" placeholder="3~32 位字母/数字" />
          </div>
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">展示昵称</label>
            <el-input v-model="createForm.nickname" placeholder="如：张三" />
          </div>
        </div>
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">初始密码（6~64 位）</label>
          <el-input v-model="createForm.password" type="password" show-password placeholder="请设置初始密码" />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">角色</label>
            <el-select v-model="createForm.role" class="w-full">
              <el-option label="普通协作者 (MEMBER)" value="MEMBER" />
              <el-option label="管理员 (ADMIN)" value="ADMIN" />
            </el-select>
          </div>
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">每日 Token 上限</label>
            <el-input-number
              v-model="createForm.dailyTokenLimit"
              :min="-1"
              :step="50000"
              class="w-full"
            />
          </div>
        </div>
      </div>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitCreateUser">创建账号</el-button>
      </template>
    </el-dialog>

    <!-- Edit Quota Dialog -->
    <el-dialog v-model="quotaVisible" title="调整每日 Token 上限" width="380px" append-to-body>
      <div class="space-y-2">
        <p class="text-[12.5px] text-hx-t2">
          目标成员：<strong>{{ activeRow?.nickname }}</strong>（输入 -1 表示不限额度）
        </p>
        <el-input-number v-model="quotaValue" :min="-1" :step="50000" class="w-full" />
      </div>
      <template #footer>
        <el-button @click="quotaVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitQuota">保存</el-button>
      </template>
    </el-dialog>

    <!-- Reset Password Dialog -->
    <el-dialog v-model="resetPwdVisible" title="重置成员登录密码" width="380px" append-to-body>
      <div class="space-y-2">
        <p class="text-[12.5px] text-hx-t2">
          目标成员：<strong>{{ activeRow?.nickname }}</strong>
        </p>
        <el-input v-model="newPwdValue" type="password" show-password placeholder="请输入 6~64 位新密码" />
      </div>
      <template #footer>
        <el-button @click="resetPwdVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitResetPwd">确认重置</el-button>
      </template>
    </el-dialog>
  </el-drawer>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { useAuthStore } from '@/stores/auth';
import { useTeamStore } from '@/stores/team';
import { formatTokens } from '@/utils/format';
import type { UserSummaryResult } from '@/types/api';
import HelixIcon from '@/components/icons/HelixIcon.vue';

const props = defineProps<{
  modelValue: boolean;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void;
}>();

const authStore = useAuthStore();
const teamStore = useTeamStore();

const submitting = ref(false);
const createVisible = ref(false);
const createForm = reactive({
  username: '',
  nickname: '',
  password: '',
  role: 'MEMBER',
  dailyTokenLimit: 200000
});

const activeRow = ref<UserSummaryResult | null>(null);
const quotaVisible = ref(false);
const quotaValue = ref(200000);
const resetPwdVisible = ref(false);
const newPwdValue = ref('');

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      teamStore.fetchUsers();
    }
  }
);

async function submitCreateUser() {
  if (!createForm.username.trim() || !createForm.nickname.trim() || createForm.password.length < 6) {
    ElMessage.warning('请完整填写用户名、昵称与至少 6 位密码');
    return;
  }
  submitting.value = true;
  try {
    await teamStore.createUser({ ...createForm });
    createVisible.value = false;
    createForm.username = '';
    createForm.nickname = '';
    createForm.password = '';
    createForm.role = 'MEMBER';
    createForm.dailyTokenLimit = 200000;
    ElMessage.success('协作者账号已创建');
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '创建失败');
  } finally {
    submitting.value = false;
  }
}

async function handleToggleStatus(row: UserSummaryResult, enabled: boolean) {
  try {
    await teamStore.toggleUserStatus(row.id, enabled);
    ElMessage.success(enabled ? `已启用 ${row.nickname}` : `已禁用 ${row.nickname}`);
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '操作失败');
  }
}

function openQuotaDialog(row: UserSummaryResult) {
  activeRow.value = row;
  quotaValue.value = row.dailyTokenLimit;
  quotaVisible.value = true;
}

async function submitQuota() {
  if (!activeRow.value) return;
  submitting.value = true;
  try {
    await teamStore.updateUserQuota(activeRow.value.id, quotaValue.value);
    quotaVisible.value = false;
    ElMessage.success('每日配额已更新');
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '更新配额失败');
  } finally {
    submitting.value = false;
  }
}

async function handleResetQuota(row: UserSummaryResult) {
  try {
    await teamStore.resetUserQuota(row.id);
    ElMessage.success(`已清零 ${row.nickname} 今日已用额度`);
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '重置失败');
  }
}

function openResetPwd(row: UserSummaryResult) {
  activeRow.value = row;
  newPwdValue.value = '';
  resetPwdVisible.value = true;
}

async function submitResetPwd() {
  if (!activeRow.value || newPwdValue.value.length < 6) {
    ElMessage.warning('请输入至少 6 位新密码');
    return;
  }
  submitting.value = true;
  try {
    await teamStore.resetUserPassword(activeRow.value.id, newPwdValue.value);
    resetPwdVisible.value = false;
    ElMessage.success(`已重置 ${activeRow.value.nickname} 的密码`);
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '重置密码失败');
  } finally {
    submitting.value = false;
  }
}
</script>
