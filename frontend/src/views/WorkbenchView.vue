<template>
  <div class="flex h-screen w-screen flex-col overflow-hidden bg-hx-canvas">
    <TopNavBar
      mode="workbench"
      @open-activity="activityDrawerOpen = true"
      @open-users="usersDrawerOpen = true"
      @open-settings="settingsDrawerOpen = true"
      @repo-changed="handleRepoChanged"
    />

    <!-- Three-Pane Collaborative Workbench -->
    <div class="flex min-h-0 flex-1 overflow-hidden">
      <LeftSidebar
        ref="leftSidebarRef"
        :selected-file-path="activeFile"
        @select-task="handleSelectTask"
        @select-file="handleSelectFile"
      />

      <CenterStage
        v-model:stage-mode="stageMode"
        v-model:active-file="activeFile"
        :reveal-line="revealLine"
        @inspect-evidence="handleInspectEvidence"
        @quick-import-demo="handleQuickImportDemo"
        @open-create-task="leftSidebarRef?.openCreateTask()"
      />

      <RightInspector @select-task="handleSelectTask" />
    </div>

    <!-- Topbar Collaboration & Admin Drawers -->
    <TeamActivityDrawer v-model="activityDrawerOpen" @select-task="handleSelectTask" />
    <UserAdminDrawer v-if="authStore.isAdmin" v-model="usersDrawerOpen" />
    <SettingsDrawer v-if="authStore.isAdmin" v-model="settingsDrawerOpen" />
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import { useAuthStore } from '@/stores/auth';
import { useRepoStore } from '@/stores/repo';
import { useTaskStore } from '@/stores/task';
import { useTeamStore } from '@/stores/team';
import TopNavBar from '@/components/layout/TopNavBar.vue';
import LeftSidebar from '@/components/workbench/LeftSidebar.vue';
import CenterStage from '@/components/workbench/CenterStage.vue';
import RightInspector from '@/components/workbench/RightInspector.vue';
import TeamActivityDrawer from '@/components/drawers/TeamActivityDrawer.vue';
import UserAdminDrawer from '@/components/drawers/UserAdminDrawer.vue';
import SettingsDrawer from '@/components/drawers/SettingsDrawer.vue';

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();
const repoStore = useRepoStore();
const taskStore = useTaskStore();
const teamStore = useTeamStore();

const leftSidebarRef = ref<InstanceType<typeof LeftSidebar> | null>(null);
const stageMode = ref<'timeline' | 'diff'>('timeline');
const activeFile = ref('');
const revealLine = ref(1);

const activityDrawerOpen = ref(false);
const usersDrawerOpen = ref(false);
const settingsDrawerOpen = ref(false);

async function handleRepoChanged(repoId: number) {
  activeFile.value = '';
  taskStore.resetSelection();
  await taskStore.fetchTasks(repoId);
}

async function handleSelectTask(taskId: number) {
  const detail = await taskStore.selectTask(taskId);
  if (detail && detail.repoId !== repoStore.currentRepoId) {
    await repoStore.selectRepo(detail.repoId);
    await taskStore.fetchTasks(detail.repoId);
  }
  if (taskStore.changedFiles.length > 0) {
    activeFile.value = taskStore.changedFiles[0];
  } else {
    activeFile.value = '';
  }
  revealLine.value = 1;
}

function handleSelectFile(filePath: string) {
  activeFile.value = filePath;
  revealLine.value = 1;
  stageMode.value = 'diff';
}

function handleInspectEvidence(filePath: string, startLine: number) {
  activeFile.value = filePath;
  revealLine.value = startLine;
  stageMode.value = 'diff';
}

async function handleQuickImportDemo() {
  try {
    const created = await repoStore.importRepo({
      repoUrl: 'LOCAL_DEMO',
      platformType: 'LOCAL_DEMO'
    });
    await taskStore.fetchTasks(created.id);
    ElMessage.success(`内置演示靶场 ${created.name} 导入成功，正在构建双螺旋索引`);
    repoStore
      .reindexRepo(created.id)
      .then(() => ElMessage.success('双螺旋索引构建完成'))
      .catch(() => {});
  } catch (err: unknown) {
    ElMessage.error(err instanceof Error ? err.message : '导入演示靶场失败');
  }
}

// Auto-pick first changed file when a live task produces its first diff
watch(
  () => taskStore.changedFiles,
  (files) => {
    if (files.length > 0 && !activeFile.value) {
      activeFile.value = files[0];
    }
  }
);

onMounted(async () => {
  await Promise.allSettled([authStore.fetchMe(), teamStore.fetchUsageStats(), repoStore.fetchRepos(true)]);

  const queryTaskId = Number(route.query.taskId || 0);
  if (queryTaskId > 0) {
    await handleSelectTask(queryTaskId);
    leftSidebarRef.value?.switchTab('tasks');
    router.replace({ path: '/', query: {} });
  } else if (repoStore.currentRepoId) {
    await taskStore.fetchTasks(repoStore.currentRepoId);
  }
});

onBeforeUnmount(() => {
  taskStore.disconnectStream();
});
</script>
