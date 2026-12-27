<template>
  <header
    class="flex h-[52px] shrink-0 items-center justify-between border-b border-hx-border bg-hx-surface px-4 select-none"
  >
    <!-- Left: Brand + Repo Selector -->
    <div class="flex min-w-0 items-center gap-3">
      <button
        type="button"
        class="flex items-center gap-2 rounded-md px-1 py-1 text-left transition-colors hover:bg-hx-subtle"
        @click="router.push('/')"
      >
        <HelixLogo :size="24" />
        <span class="text-[16px] font-semibold tracking-tight text-hx-t1">Helix</span>
      </button>

      <div class="h-4 w-[1px] bg-hx-border" />

      <template v-if="mode === 'workbench'">
        <div class="flex items-center gap-1.5">
          <el-select
            :model-value="repoStore.currentRepoId ?? undefined"
            placeholder="请选择代码仓库"
            size="small"
            class="w-[220px]"
            :loading="repoStore.loadingRepos"
            @change="handleSelectRepo"
          >
            <el-option
              v-for="repo in repoStore.repos"
              :key="repo.id"
              :label="repo.name"
              :value="repo.id"
            >
              <div class="flex items-center justify-between gap-2">
                <span class="truncate text-[13px] font-medium">{{ repo.name }}</span>
                <span
                  class="rounded px-1.5 py-0.5 text-[10px] font-medium"
                  :class="
                    repo.indexStatus === 'READY'
                      ? 'bg-[var(--hx-success-soft)] text-[var(--hx-success)]'
                      : repo.indexStatus === 'FAILED'
                        ? 'bg-[var(--hx-danger-soft)] text-[var(--hx-danger)]'
                        : 'bg-hx-brand-soft text-hx-brand'
                  "
                >
                  {{ repo.platformType === 'LOCAL_DEMO' ? 'DEMO' : repo.platformType }}
                </span>
              </div>
            </el-option>
          </el-select>

          <div
            v-if="repoStore.currentRepo"
            class="hidden items-center gap-1.5 rounded-md border border-hx-border bg-hx-subtle px-2 py-1 text-[11px] text-hx-t2 xl:flex"
          >
            <HelixIcon name="branch" :size="12" class="text-hx-t3" />
            <span class="font-mono">{{ repoStore.currentRepo.defaultBranch }}</span>
            <span class="text-hx-border-strong">|</span>
            <span class="tabular-nums">{{ repoStore.currentRepo.symbolCount }} 符号</span>
            <span
              class="ml-0.5 inline-block h-1.5 w-1.5 rounded-full"
              :class="
                repoStore.currentRepo.indexStatus === 'READY'
                  ? 'bg-[var(--hx-success)]'
                  : repoStore.currentRepo.indexStatus === 'FAILED'
                    ? 'bg-[var(--hx-danger)]'
                    : 'bg-hx-brand'
              "
            />
          </div>

          <template v-if="authStore.isAdmin">
            <button
              type="button"
              class="flex h-7 items-center gap-1 rounded-md border border-hx-border bg-hx-surface px-2.5 text-[12px] font-medium text-hx-t1 transition-colors hover:border-hx-brand hover:text-hx-brand"
              @click="importDialogVisible = true"
            >
              <HelixIcon name="import" :size="13" />
              <span>导入仓库</span>
            </button>

            <button
              v-if="repoStore.currentRepo"
              type="button"
              :disabled="repoStore.reindexing"
              class="flex h-7 w-7 items-center justify-center rounded-md border border-hx-border bg-hx-surface text-hx-t2 transition-colors hover:border-hx-brand hover:text-hx-brand disabled:opacity-50"
              title="重建双螺旋索引（AST + 向量 + Git 演进）"
              @click="handleReindex"
            >
              <HelixIcon name="sync" :size="13" :spin="repoStore.reindexing" />
            </button>

            <button
              v-if="repoStore.currentRepo"
              type="button"
              class="flex h-7 w-7 items-center justify-center rounded-md border border-hx-border bg-hx-surface text-hx-t2 transition-colors hover:border-[var(--hx-danger)] hover:text-[var(--hx-danger)]"
              title="删除当前仓库"
              @click="handleDeleteRepo"
            >
              <HelixIcon name="trash" :size="13" />
            </button>
          </template>
        </div>
      </template>

      <template v-else>
        <button
          type="button"
          class="flex h-7 items-center gap-1.5 rounded-md border border-hx-border bg-hx-subtle px-2.5 text-[12px] font-medium text-hx-t1 transition-colors hover:border-hx-brand hover:text-hx-brand"
          @click="router.push('/')"
        >
          <HelixIcon name="arrow-left" :size="13" />
          <span>返回协作工作台</span>
        </button>
        <span class="text-[13px] font-medium text-hx-t2">基准评测与消融实验看板</span>
      </template>
    </div>

    <!-- Right: Quota + Navigation + Drawers + Dark Mode + User -->
    <div class="flex items-center gap-2">
      <!-- Personal Daily Token Quota Capsule -->
      <div
        v-if="authStore.user"
        class="hidden items-center gap-2 rounded-md border border-hx-border bg-hx-subtle px-2.5 py-1 md:flex"
        :title="`今日已结算 Token: ${authStore.user.todayUsedTokens.toLocaleString()}`"
      >
        <span class="text-[11px] text-hx-t3">今日额度</span>
        <template v-if="authStore.isUnlimitedQuota">
          <span class="tabular-nums text-[12px] font-medium text-hx-t1">
            {{ formatTokens(authStore.user.todayUsedTokens) }} / 不限
          </span>
        </template>
        <template v-else>
          <div class="h-1.5 w-16 overflow-hidden rounded-full bg-hx-hover">
            <div
              class="h-full rounded-full transition-all"
              :style="{ width: `${authStore.quotaPercent}%` }"
              :class="
                authStore.user.quotaExceeded
                  ? 'bg-[var(--hx-danger)]'
                  : authStore.quotaPercent >= 80
                    ? 'bg-[var(--hx-warning)]'
                    : 'bg-hx-brand'
              "
            />
          </div>
          <span
            class="tabular-nums text-[12px] font-medium"
            :class="authStore.user.quotaExceeded ? 'text-[var(--hx-danger)]' : 'text-hx-t1'"
          >
            {{ formatTokens(authStore.user.todayUsedTokens) }} /
            {{ formatTokens(authStore.user.dailyTokenLimit) }}
          </span>
        </template>
      </div>

      <!-- Benchmark Lab Link -->
      <button
        v-if="mode === 'workbench'"
        type="button"
        class="flex h-8 items-center gap-1.5 rounded-md px-2.5 text-[12px] font-medium text-hx-t2 transition-colors hover:bg-hx-subtle hover:text-hx-brand"
        @click="router.push('/eval')"
      >
        <HelixIcon name="chart" :size="14" />
        <span class="hidden lg:inline">基准评测</span>
      </button>

      <!-- Team Activity & Usage Drawer -->
      <button
        type="button"
        class="flex h-8 items-center gap-1.5 rounded-md px-2.5 text-[12px] font-medium text-hx-t2 transition-colors hover:bg-hx-subtle hover:text-hx-brand"
        @click="emit('open-activity')"
      >
        <HelixIcon name="activity" :size="14" />
        <span class="hidden lg:inline">团队动态</span>
      </button>

      <!-- Admin Users Drawer -->
      <button
        v-if="authStore.isAdmin"
        type="button"
        class="flex h-8 items-center gap-1.5 rounded-md px-2.5 text-[12px] font-medium text-hx-t2 transition-colors hover:bg-hx-subtle hover:text-hx-brand"
        @click="emit('open-users')"
      >
        <HelixIcon name="users" :size="14" />
        <span class="hidden lg:inline">成员管理</span>
      </button>

      <!-- Admin Settings Drawer -->
      <button
        v-if="authStore.isAdmin"
        type="button"
        class="flex h-8 items-center gap-1.5 rounded-md px-2.5 text-[12px] font-medium text-hx-t2 transition-colors hover:bg-hx-subtle hover:text-hx-brand"
        @click="emit('open-settings')"
      >
        <HelixIcon name="settings" :size="14" />
        <span class="hidden lg:inline">系统设置</span>
      </button>

      <!-- 1-Click Dark Mode Toggle -->
      <button
        type="button"
        class="flex h-8 w-8 items-center justify-center rounded-md border border-hx-border bg-hx-subtle text-hx-t2 transition-colors hover:border-hx-brand hover:text-hx-brand"
        :title="themeStore.isDark ? '切换浅色模式' : '切换暗色模式'"
        @click="themeStore.toggleTheme()"
      >
        <HelixIcon :name="themeStore.isDark ? 'sun' : 'moon'" :size="15" />
      </button>

      <!-- User Profile Dropdown -->
      <el-dropdown trigger="click" @command="handleUserMenu">
        <button
          type="button"
          class="flex h-8 items-center gap-2 rounded-md border border-hx-border bg-hx-surface pl-1.5 pr-2.5 text-[12px] text-hx-t1 transition-colors hover:border-hx-brand"
        >
          <span
            class="flex h-5 w-5 items-center justify-center rounded-full bg-hx-brand text-[11px] font-semibold text-white"
          >
            {{ userInitial }}
          </span>
          <span class="max-w-[90px] truncate font-medium">{{ authStore.user?.nickname }}</span>
          <span
            v-if="authStore.isAdmin"
            class="rounded bg-hx-brand-soft px-1 py-0.5 text-[10px] font-medium text-hx-brand"
          >
            ADMIN
          </span>
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="password">
              <div class="flex items-center gap-2">
                <HelixIcon name="lock" :size="14" />
                <span>修改密码</span>
              </div>
            </el-dropdown-item>
            <el-dropdown-item divided command="logout">
              <div class="flex items-center gap-2 text-[var(--hx-danger)]">
                <HelixIcon name="logout" :size="14" />
                <span>退出登录</span>
              </div>
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </div>

    <!-- Import Repository Dialog (Admin) -->
    <el-dialog v-model="importDialogVisible" title="导入 Java Maven 代码仓库" width="480px" destroy-on-close>
      <div class="mb-4 flex rounded-lg border border-hx-border bg-hx-subtle p-1">
        <button
          type="button"
          class="flex-1 rounded-md py-1.5 text-[13px] font-medium transition-colors"
          :class="
            importTab === 'demo'
              ? 'bg-hx-surface text-hx-brand shadow-sm'
              : 'text-hx-t2 hover:text-hx-t1'
          "
          @click="importTab = 'demo'"
        >
          内置演示靶场 (LOCAL_DEMO)
        </button>
        <button
          type="button"
          class="flex-1 rounded-md py-1.5 text-[13px] font-medium transition-colors"
          :class="
            importTab === 'git'
              ? 'bg-hx-surface text-hx-brand shadow-sm'
              : 'text-hx-t2 hover:text-hx-t1'
          "
          @click="importTab = 'git'"
        >
          GitHub / Git 仓库
        </button>
      </div>

      <div v-if="importTab === 'demo'" class="space-y-3">
        <div class="rounded-lg border border-hx-border bg-hx-subtle p-3.5 text-[13px] leading-relaxed text-hx-t2">
          一键导入内置的 Spring Boot + H2 演示靶场仓库（含多组真实缺陷与预设 Issue），导入后自动同步 Issue 列表，便于快速体验完整的定位、修复与沙箱验证闭环。
        </div>
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">自定义展示名称（可选）</label>
          <el-input v-model="demoName" placeholder="demo-spring-boot-app" />
        </div>
      </div>

      <div v-else class="space-y-3">
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">Git 仓库 URL</label>
          <el-input v-model="gitForm.repoUrl" placeholder="https://github.com/owner/java-repo.git" />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">展示名称（可选）</label>
            <el-input v-model="gitForm.name" placeholder="自动解析" />
          </div>
          <div>
            <label class="mb-1 block text-[12px] font-medium text-hx-t2">基线分支（可选）</label>
            <el-input v-model="gitForm.branch" placeholder="main / master" />
          </div>
        </div>
      </div>

      <template #footer>
        <div class="flex justify-end gap-2">
          <el-button @click="importDialogVisible = false">取消</el-button>
          <el-button type="primary" :loading="importing" @click="submitImport">
            {{ importTab === 'demo' ? '一键导入靶场' : '开始导入' }}
          </el-button>
        </div>
      </template>
    </el-dialog>

    <!-- Change Password Dialog -->
    <el-dialog v-model="pwdDialogVisible" title="修改个人密码" width="400px" destroy-on-close>
      <div class="space-y-3">
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">原密码</label>
          <el-input v-model="pwdForm.oldPassword" type="password" show-password placeholder="请输入当前密码" />
        </div>
        <div>
          <label class="mb-1 block text-[12px] font-medium text-hx-t2">新密码（6~64 位）</label>
          <el-input v-model="pwdForm.newPassword" type="password" show-password placeholder="请输入新密码" />
        </div>
      </div>
      <template #footer>
        <div class="flex justify-end gap-2">
          <el-button @click="pwdDialogVisible = false">取消</el-button>
          <el-button type="primary" :loading="savingPwd" @click="submitPassword">保存</el-button>
        </div>
      </template>
    </el-dialog>
  </header>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import { useAuthStore } from '@/stores/auth';
import { useRepoStore } from '@/stores/repo';
import { useTaskStore } from '@/stores/task';
import { useThemeStore } from '@/stores/theme';
import { formatTokens } from '@/utils/format';
import HelixLogo from '@/components/icons/HelixLogo.vue';
import HelixIcon from '@/components/icons/HelixIcon.vue';

withDefaults(
  defineProps<{
    mode?: 'workbench' | 'eval';
  }>(),
  {
    mode: 'workbench'
  }
);

const emit = defineEmits<{
  (e: 'open-activity'): void;
  (e: 'open-users'): void;
  (e: 'open-settings'): void;
  (e: 'repo-changed', repoId: number): void;
}>();

const router = useRouter();
const authStore = useAuthStore();
const repoStore = useRepoStore();
const taskStore = useTaskStore();
const themeStore = useThemeStore();

const importDialogVisible = ref(false);
const importTab = ref<'demo' | 'git'>('demo');
const demoName = ref('');
const gitForm = reactive({
  repoUrl: '',
  name: '',
  branch: ''
});
const importing = ref(false);

const pwdDialogVisible = ref(false);
const savingPwd = ref(false);
const pwdForm = reactive({
  oldPassword: '',
  newPassword: ''
});

const userInitial = computed(() => {
  const nick = authStore.user?.nickname || authStore.user?.username || 'U';
  return nick.slice(0, 1).toUpperCase();
});

async function handleSelectRepo(repoId: number) {
  await repoStore.selectRepo(repoId);
  emit('repo-changed', repoId);
}

async function submitImport() {
  importing.value = true;
  try {
    const payload =
      importTab.value === 'demo'
        ? {
            repoUrl: 'LOCAL_DEMO',
            name: demoName.value.trim() || undefined,
            platformType: 'LOCAL_DEMO'
          }
        : {
            repoUrl: gitForm.repoUrl.trim(),
            name: gitForm.name.trim() || undefined,
            branch: gitForm.branch.trim() || undefined
          };
    if (!payload.repoUrl) {
      ElMessage.warning('请填写 Git 仓库 URL');
      return;
    }
    const created = await repoStore.importRepo(payload);
    importDialogVisible.value = false;
    demoName.value = '';
    gitForm.repoUrl = '';
    gitForm.name = '';
    gitForm.branch = '';
    ElMessage.success(`仓库 ${created.name} 导入成功，正在同步索引与 Issue`);
    emit('repo-changed', created.id);
    // Trigger initial reindex automatically so AST/Git/Qdrant index is ready
    repoStore
      .reindexRepo(created.id)
      .then(() => ElMessage.success(`仓库 ${created.name} 双螺旋索引构建完成`))
      .catch(() => {});
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '导入仓库失败');
  } finally {
    importing.value = false;
  }
}

async function handleReindex() {
  if (!repoStore.currentRepo) return;
  try {
    const summary = await repoStore.reindexRepo(repoStore.currentRepo.id);
    ElMessage.success(
      `索引完成：${summary.symbolCount} 符号 · ${summary.callEdgeCount} 调用边 · ${summary.cochangePairCount} 共变对`
    );
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '重建索引失败');
  }
}

async function handleDeleteRepo() {
  if (!repoStore.currentRepo) return;
  try {
    await ElMessageBox.confirm(
      `确认删除仓库「${repoStore.currentRepo.name}」及其索引缓存？此操作不可撤销。`,
      '删除仓库确认',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' }
    );
    await repoStore.deleteRepo(repoStore.currentRepo.id);
    taskStore.resetSelection();
    ElMessage.success('仓库已删除');
    if (repoStore.currentRepoId) {
      emit('repo-changed', repoStore.currentRepoId);
    }
  } catch (err: unknown) {
    if (err !== 'cancel' && err instanceof Error) {
      ElMessage.error(err.message);
    }
  }
}

function handleUserMenu(cmd: string) {
  if (cmd === 'password') {
    pwdForm.oldPassword = '';
    pwdForm.newPassword = '';
    pwdDialogVisible.value = true;
  } else if (cmd === 'logout') {
    taskStore.disconnectStream();
    authStore.logout();
    router.replace('/login');
  }
}

async function submitPassword() {
  if (!pwdForm.oldPassword || pwdForm.newPassword.length < 6) {
    ElMessage.warning('请输入原密码及至少 6 位新密码');
    return;
  }
  savingPwd.value = true;
  try {
    await authStore.changePassword(pwdForm.oldPassword, pwdForm.newPassword);
    pwdDialogVisible.value = false;
    ElMessage.success('密码已更新');
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '修改密码失败');
  } finally {
    savingPwd.value = false;
  }
}
</script>
