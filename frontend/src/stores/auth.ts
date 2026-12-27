import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { authApi } from '@/api/endpoints';
import { getStoredToken, setStoredToken } from '@/api/client';
import type { CurrentUserResult } from '@/types/api';

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string>(getStoredToken());
  const user = ref<CurrentUserResult | null>(null);
  const initialized = ref(false);

  const isAuthenticated = computed(() => Boolean(token.value));
  const isAdmin = computed(() => user.value?.role === 'ADMIN');

  const isUnlimitedQuota = computed(
    () => isAdmin.value || !user.value || user.value.dailyTokenLimit <= 0
  );

  const quotaPercent = computed(() => {
    if (!user.value || isUnlimitedQuota.value) return 0;
    const pct = (user.value.todayUsedTokens / user.value.dailyTokenLimit) * 100;
    return Math.min(100, Math.max(0, Math.round(pct)));
  });

  async function login(username: string, password: string): Promise<void> {
    const res = await authApi.login(username.trim(), password);
    token.value = res.token;
    user.value = res.user;
    initialized.value = true;
    setStoredToken(res.token);
  }

  async function fetchMe(): Promise<CurrentUserResult | null> {
    if (!token.value) {
      initialized.value = true;
      return null;
    }
    try {
      const me = await authApi.me();
      user.value = me;
      initialized.value = true;
      return me;
    } catch {
      logout();
      initialized.value = true;
      return null;
    }
  }

  async function changePassword(oldPassword: string, newPassword: string): Promise<void> {
    await authApi.changePassword(oldPassword, newPassword);
  }

  function logout(): void {
    token.value = '';
    user.value = null;
    setStoredToken('');
  }

  return {
    token,
    user,
    initialized,
    isAuthenticated,
    isAdmin,
    isUnlimitedQuota,
    quotaPercent,
    login,
    fetchMe,
    changePassword,
    logout
  };
});
