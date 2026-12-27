import { defineStore } from 'pinia';
import { ref } from 'vue';
import { teamApi, userApi } from '@/api/endpoints';
import type {
  ActivityItemResult,
  MemberUsageStatResult,
  SettingsResult,
  UpdateSettingsRequest,
  UserSummaryResult
} from '@/types/api';

export const useTeamStore = defineStore('team', () => {
  const activities = ref<ActivityItemResult[]>([]);
  const usageStats = ref<MemberUsageStatResult[]>([]);
  const users = ref<UserSummaryResult[]>([]);
  const settings = ref<SettingsResult | null>(null);

  const loadingActivities = ref(false);
  const loadingUsage = ref(false);
  const loadingUsers = ref(false);
  const loadingSettings = ref(false);

  async function fetchActivities(params?: {
    userId?: number;
    repoId?: number;
    actionType?: string;
    limit?: number;
  }): Promise<void> {
    loadingActivities.value = true;
    try {
      activities.value = await teamApi.listActivities(params);
    } finally {
      loadingActivities.value = false;
    }
  }

  async function fetchUsageStats(): Promise<void> {
    loadingUsage.value = true;
    try {
      usageStats.value = await teamApi.listUsageStats();
    } catch {
      usageStats.value = [];
    } finally {
      loadingUsage.value = false;
    }
  }

  async function fetchUsers(): Promise<void> {
    loadingUsers.value = true;
    try {
      users.value = await userApi.list();
    } finally {
      loadingUsers.value = false;
    }
  }

  async function createUser(payload: {
    username: string;
    nickname: string;
    password: string;
    role: string;
    dailyTokenLimit?: number | null;
  }): Promise<void> {
    await userApi.create(payload);
    await Promise.all([fetchUsers(), fetchUsageStats()]);
  }

  async function toggleUserStatus(id: number, enabled: boolean): Promise<void> {
    await userApi.updateStatus(id, enabled);
    await fetchUsers();
  }

  async function resetUserPassword(id: number, newPassword: string): Promise<void> {
    await userApi.resetPassword(id, newPassword);
  }

  async function updateUserQuota(id: number, dailyTokenLimit: number): Promise<void> {
    await userApi.updateQuota(id, dailyTokenLimit);
    await Promise.all([fetchUsers(), fetchUsageStats()]);
  }

  async function resetUserQuota(id: number): Promise<void> {
    await userApi.resetQuota(id);
    await Promise.all([fetchUsers(), fetchUsageStats()]);
  }

  async function fetchSettings(): Promise<SettingsResult> {
    loadingSettings.value = true;
    try {
      const res = await teamApi.getSettings();
      settings.value = res;
      return res;
    } finally {
      loadingSettings.value = false;
    }
  }

  async function updateSettings(payload: UpdateSettingsRequest): Promise<SettingsResult> {
    const res = await teamApi.updateSettings(payload);
    settings.value = res;
    return res;
  }

  return {
    activities,
    usageStats,
    users,
    settings,
    loadingActivities,
    loadingUsage,
    loadingUsers,
    loadingSettings,
    fetchActivities,
    fetchUsageStats,
    fetchUsers,
    createUser,
    toggleUserStatus,
    resetUserPassword,
    updateUserQuota,
    resetUserQuota,
    fetchSettings,
    updateSettings
  };
});
