<template>
  <div class="relative flex min-h-screen w-full items-center justify-center bg-hx-canvas px-4">
    <!-- Subtle geometric dot pattern -->
    <div
      class="pointer-events-none absolute inset-0 opacity-40"
      :style="{
        backgroundImage: themeStore.isDark
          ? 'radial-gradient(rgba(255,255,255,0.08) 1px, transparent 1px)'
          : 'radial-gradient(rgba(22,93,255,0.08) 1px, transparent 1px)',
        backgroundSize: '24px 24px'
      }"
    />

    <!-- Top-right 1-click Dark Mode toggle -->
    <button
      type="button"
      class="fixed right-5 top-5 z-20 flex h-9 w-9 items-center justify-center rounded-lg border border-hx-border bg-hx-surface text-hx-t2 transition-colors hover:border-hx-brand hover:text-hx-brand"
      :title="themeStore.isDark ? '切换浅色模式' : '切换暗色模式'"
      @click="themeStore.toggleTheme()"
    >
      <HelixIcon :name="themeStore.isDark ? 'sun' : 'moon'" :size="17" />
    </button>

    <!-- Minimalist centered ByteDance-style login card -->
    <div
      class="relative z-10 w-full max-w-[380px] rounded-xl border border-hx-border bg-hx-surface p-8 shadow-[0_8px_32px_rgba(15,23,42,0.06)] dark:shadow-[0_12px_40px_rgba(0,0,0,0.42)]"
    >
      <div class="mb-7 flex flex-col items-center text-center">
        <HelixLogo :size="36" />
        <h1 class="mt-3 text-[22px] font-semibold tracking-tight text-hx-t1">Helix</h1>
        <p class="mt-1 text-[13px] text-hx-t3">Java 代码库智能维护工作台</p>
      </div>

      <form class="space-y-4" @submit.prevent="handleSubmit">
        <div>
          <label for="hx-username" class="mb-1.5 block text-[13px] font-medium text-hx-t2">
            用户名
          </label>
          <div class="relative">
            <span class="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-hx-t3">
              <HelixIcon name="user" :size="15" />
            </span>
            <input
              id="hx-username"
              v-model="username"
              type="text"
              autocomplete="username"
              placeholder="请输入用户名"
              class="h-10 w-full rounded-md border border-hx-border bg-hx-subtle pl-9 pr-3 text-[14px] text-hx-t1 outline-none transition-colors placeholder:text-hx-t3 focus:border-hx-brand focus:bg-hx-surface"
              required
            />
          </div>
        </div>

        <div>
          <label for="hx-password" class="mb-1.5 block text-[13px] font-medium text-hx-t2">
            密码
          </label>
          <div class="relative">
            <span class="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-hx-t3">
              <HelixIcon name="lock" :size="15" />
            </span>
            <input
              id="hx-password"
              v-model="password"
              :type="showPassword ? 'text' : 'password'"
              autocomplete="current-password"
              placeholder="请输入密码"
              class="h-10 w-full rounded-md border border-hx-border bg-hx-subtle pl-9 pr-9 text-[14px] text-hx-t1 outline-none transition-colors placeholder:text-hx-t3 focus:border-hx-brand focus:bg-hx-surface"
              required
            />
            <button
              type="button"
              tabindex="-1"
              class="absolute right-2.5 top-1/2 -translate-y-1/2 rounded p-1 text-hx-t3 transition-colors hover:text-hx-t1"
              :title="showPassword ? '隐藏密码' : '显示密码'"
              @click="showPassword = !showPassword"
            >
              <HelixIcon name="eye" :size="15" />
            </button>
          </div>
        </div>

        <div
          v-if="errorMsg"
          class="flex items-center gap-2 rounded-md border border-[var(--hx-danger)]/30 bg-[var(--hx-danger-soft)] px-3 py-2 text-[12px] text-[var(--hx-danger)]"
        >
          <HelixIcon name="alert" :size="14" />
          <span>{{ errorMsg }}</span>
        </div>

        <button
          type="submit"
          :disabled="submitting"
          class="mt-2 flex h-10 w-full items-center justify-center gap-2 rounded-md bg-hx-brand text-[14px] font-medium text-white transition-colors hover:bg-hx-brand-hover disabled:cursor-not-allowed disabled:opacity-60"
        >
          <HelixIcon v-if="submitting" name="spinner" :size="15" spin />
          <span>{{ submitting ? '登录中...' : '登录' }}</span>
        </button>
      </form>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useAuthStore } from '@/stores/auth';
import { useThemeStore } from '@/stores/theme';
import HelixLogo from '@/components/icons/HelixLogo.vue';
import HelixIcon from '@/components/icons/HelixIcon.vue';

const router = useRouter();
const route = useRoute();
const authStore = useAuthStore();
const themeStore = useThemeStore();

const username = ref('');
const password = ref('');
const showPassword = ref(false);
const submitting = ref(false);
const errorMsg = ref('');

async function handleSubmit() {
  if (!username.value.trim() || !password.value) {
    errorMsg.value = '请输入用户名和密码';
    return;
  }
  errorMsg.value = '';
  submitting.value = true;
  try {
    await authStore.login(username.value, password.value);
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/';
    await router.replace(redirect || '/');
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '登录失败，请检查账号或密码';
  } finally {
    submitting.value = false;
  }
}
</script>
