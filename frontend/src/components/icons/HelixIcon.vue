<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    :stroke-width="strokeWidth"
    stroke-linecap="round"
    stroke-linejoin="round"
    :class="['shrink-0 inline-block', spin ? 'animate-spin' : '']"
    aria-hidden="true"
  >
    <template v-if="name === 'sun'">
      <circle cx="12" cy="12" r="4.2" />
      <path d="M12 2.5v2.2M12 19.3v2.2M4.9 4.9l1.6 1.6M17.5 17.5l1.6 1.6M2.5 12h2.2M19.3 12h2.2M4.9 19.1l1.6-1.6M17.5 6.5l1.6-1.6" />
    </template>
    <template v-else-if="name === 'moon'">
      <path d="M20.2 14.8A8.5 8.5 0 0 1 9.2 3.8a8.5 8.5 0 1 0 11 11z" />
    </template>
    <template v-else-if="name === 'user'">
      <circle cx="12" cy="8" r="4" />
      <path d="M4.5 20a7.5 7.5 0 0 1 15 0" />
    </template>
    <template v-else-if="name === 'lock'">
      <rect x="4.5" y="11" width="15" height="9.5" rx="2.2" />
      <path d="M8 11V7.5a4 4 0 0 1 8 0V11" />
    </template>
    <template v-else-if="name === 'users'">
      <circle cx="9" cy="8" r="3.5" />
      <path d="M3 19.5a6 6 0 0 1 12 0" />
      <circle cx="17" cy="9" r="2.7" />
      <path d="M16.8 14.5a4.8 4.8 0 0 1 4.2 5" />
    </template>
    <template v-else-if="name === 'settings'">
      <circle cx="12" cy="12" r="3" />
      <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h.01a1.65 1.65 0 0 0 .99-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v.01a1.65 1.65 0 0 0 1.51.99H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z" />
    </template>
    <template v-else-if="name === 'activity'">
      <polyline points="3 12 7 12 10 4.5 14 19.5 17 12 21 12" />
    </template>
    <template v-else-if="name === 'chart'">
      <path d="M4 20V10M10 20V4M16 20v-7M22 20H2" />
    </template>
    <template v-else-if="name === 'workbench'">
      <rect x="3" y="4" width="18" height="16" rx="2" />
      <path d="M9 4v16M15.5 4v16" />
    </template>
    <template v-else-if="name === 'logout'">
      <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
      <polyline points="16 17 21 12 16 7" />
      <line x1="21" y1="12" x2="9" y2="12" />
    </template>
    <template v-else-if="name === 'repo'">
      <path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20" />
      <path d="M6.5 3H20v18H6.5A2.5 2.5 0 0 1 4 18.5v-13A2.5 2.5 0 0 1 6.5 3z" />
      <line x1="9" y1="8" x2="16" y2="8" />
    </template>
    <template v-else-if="name === 'branch'">
      <circle cx="6" cy="6" r="2.5" />
      <circle cx="6" cy="18" r="2.5" />
      <circle cx="18" cy="8" r="2.5" />
      <path d="M6 8.5v7M18 10.5c0 4-3 5.5-12 5.5" />
    </template>
    <template v-else-if="name === 'commit'">
      <circle cx="12" cy="12" r="3.5" />
      <line x1="3" y1="12" x2="8.5" y2="12" />
      <line x1="15.5" y1="12" x2="21" y2="12" />
    </template>
    <template v-else-if="name === 'git-pr'">
      <circle cx="6" cy="6" r="2.5" />
      <circle cx="6" cy="18" r="2.5" />
      <circle cx="18" cy="18" r="2.5" />
      <path d="M6 8.5v7M18 15.5V9a3 3 0 0 0-3-3h-3.5" />
      <polyline points="13.5 4 11.5 6 13.5 8" />
    </template>
    <template v-else-if="name === 'git-merge'">
      <circle cx="6" cy="6" r="2.5" />
      <circle cx="6" cy="18" r="2.5" />
      <circle cx="18" cy="16" r="2.5" />
      <path d="M6 8.5v7M8.5 7.5C13 9 15 11.2 16 14" />
    </template>
    <template v-else-if="name === 'conflict'">
      <path d="M12 3L2.8 19.5a1.2 1.2 0 0 0 1.05 1.8h16.3a1.2 1.2 0 0 0 1.05-1.8L12 3z" />
      <line x1="12" y1="9.5" x2="12" y2="14" />
      <circle cx="12" cy="17.2" r="0.7" fill="currentColor" stroke="none" />
    </template>
    <template v-else-if="name === 'sync' || name === 'refresh'">
      <path d="M21 12a9 9 0 0 1-15.4 6.36L3 16" />
      <path d="M3 12a9 9 0 0 1 15.4-6.36L21 8" />
      <polyline points="21 3 21 8 16 8" />
      <polyline points="3 21 3 16 8 16" />
    </template>
    <template v-else-if="name === 'import'">
      <path d="M12 3v12" />
      <polyline points="7.5 10.5 12 15 16.5 10.5" />
      <path d="M4 16v3a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-3" />
    </template>
    <template v-else-if="name === 'folder'">
      <path d="M3 7a2 2 0 0 1 2-2h4.6l2 2.5H19a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7z" />
    </template>
    <template v-else-if="name === 'folder-open'">
      <path d="M3 7a2 2 0 0 1 2-2h4.4l2 2.4H19a2 2 0 0 1 2 2v1.6H6.2a2 2 0 0 0-1.9 1.4L3 18V7z" />
      <path d="M3 18l1.6-5.2A1.8 1.8 0 0 1 6.3 11.5h14.4a1.2 1.2 0 0 1 1.15 1.55L20 18.5a1.8 1.8 0 0 1-1.7 1.2H4.6A1.6 1.6 0 0 1 3 18z" />
    </template>
    <template v-else-if="name === 'file'">
      <path d="M14 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z" />
      <polyline points="14 3 14 9 20 9" />
    </template>
    <template v-else-if="name === 'file-java'">
      <path d="M14 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z" />
      <polyline points="14 3 14 9 20 9" />
      <path d="M10 13.5l-2 2 2 2M14 13.5l2 2-2 2" />
    </template>
    <template v-else-if="name === 'file-config'">
      <path d="M14 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z" />
      <polyline points="14 3 14 9 20 9" />
      <line x1="8" y1="14" x2="16" y2="14" />
      <line x1="8" y1="17.5" x2="13" y2="17.5" />
    </template>
    <template v-else-if="name === 'code'">
      <polyline points="8 6 2 12 8 18" />
      <polyline points="16 6 22 12 16 18" />
      <line x1="13.5" y1="4.5" x2="10.5" y2="19.5" />
    </template>
    <template v-else-if="name === 'diff'">
      <rect x="3" y="4" width="18" height="16" rx="2" />
      <line x1="12" y1="4" x2="12" y2="20" />
      <line x1="6" y1="10" x2="9" y2="10" />
      <line x1="15" y1="10" x2="18" y2="10" />
      <line x1="16.5" y1="8.5" x2="16.5" y2="11.5" />
      <line x1="6" y1="14.5" x2="9" y2="14.5" />
    </template>
    <template v-else-if="name === 'terminal'">
      <rect x="3" y="4" width="18" height="16" rx="2" />
      <polyline points="7.5 10 10.5 12.5 7.5 15" />
      <line x1="12.5" y1="15" x2="16.5" y2="15" />
    </template>
    <template v-else-if="name === 'book'">
      <path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H12v17H6.5A2.5 2.5 0 0 0 4 22V5.5z" />
      <path d="M20 5.5A2.5 2.5 0 0 0 17.5 3H12v17h5.5a2.5 2.5 0 0 1 2.5 2V5.5z" />
    </template>
    <template v-else-if="name === 'issue'">
      <circle cx="12" cy="12" r="9" />
      <circle cx="12" cy="12" r="2.2" fill="currentColor" stroke="none" />
    </template>
    <template v-else-if="name === 'task'">
      <rect x="4" y="4" width="16" height="16" rx="2.5" />
      <polyline points="8.5 12.2 11 14.7 15.8 9.5" />
    </template>
    <template v-else-if="name === 'play'">
      <polygon points="7 5 19 12 7 19 7 5" fill="currentColor" stroke="none" />
    </template>
    <template v-else-if="name === 'target'">
      <circle cx="12" cy="12" r="8" />
      <circle cx="12" cy="12" r="3.5" />
      <path d="M12 2v3M12 19v3M2 12h3M19 12h3" />
    </template>
    <template v-else-if="name === 'stop'">
      <rect x="6" y="6" width="12" height="12" rx="2" fill="currentColor" stroke="none" />
    </template>
    <template v-else-if="name === 'plus'">
      <line x1="12" y1="5" x2="12" y2="19" />
      <line x1="5" y1="12" x2="19" y2="12" />
    </template>
    <template v-else-if="name === 'filter'">
      <polygon points="3 5 21 5 14 13 14 19 10 21 10 13 3 5" />
    </template>
    <template v-else-if="name === 'search'">
      <circle cx="11" cy="11" r="7" />
      <line x1="20" y1="20" x2="16.2" y2="16.2" />
    </template>
    <template v-else-if="name === 'cpu'">
      <rect x="7" y="7" width="10" height="10" rx="1.8" />
      <path d="M9.5 3v4M14.5 3v4M9.5 17v4M14.5 17v4M3 9.5h4M3 14.5h4M17 9.5h4M17 14.5h4" />
    </template>
    <template v-else-if="name === 'shield'">
      <path d="M12 3l7.5 3v5.5c0 4.8-3.2 8.2-7.5 9.5-4.3-1.3-7.5-4.7-7.5-9.5V6L12 3z" />
    </template>
    <template v-else-if="name === 'alert'">
      <circle cx="12" cy="12" r="9" />
      <line x1="12" y1="8" x2="12" y2="12.5" />
      <circle cx="12" cy="16" r="0.8" fill="currentColor" stroke="none" />
    </template>
    <template v-else-if="name === 'check-circle'">
      <circle cx="12" cy="12" r="9" />
      <polyline points="8.5 12.4 10.9 14.8 15.8 9.6" />
    </template>
    <template v-else-if="name === 'x-circle'">
      <circle cx="12" cy="12" r="9" />
      <line x1="9" y1="9" x2="15" y2="15" />
      <line x1="15" y1="9" x2="9" y2="15" />
    </template>
    <template v-else-if="name === 'clock'">
      <circle cx="12" cy="12" r="9" />
      <polyline points="12 7 12 12 15.5 14" />
    </template>
    <template v-else-if="name === 'spinner'">
      <path d="M21 12a9 9 0 1 1-3.2-6.9" />
    </template>
    <template v-else-if="name === 'spark'">
      <path d="M12 3l2.2 5.8L20 11l-5.8 2.2L12 19l-2.2-5.8L4 11l5.8-2.2L12 3z" />
    </template>
    <template v-else-if="name === 'download'">
      <path d="M12 4v11" />
      <polyline points="7.5 11.5 12 16 16.5 11.5" />
      <path d="M4 19h16" />
    </template>
    <template v-else-if="name === 'copy'">
      <rect x="9" y="9" width="11" height="11" rx="2" />
      <path d="M5 15H4a1.8 1.8 0 0 1-1.8-1.8V4.8A1.8 1.8 0 0 1 4 3h8.4A1.8 1.8 0 0 1 14.2 4.8V6" />
    </template>
    <template v-else-if="name === 'check'">
      <polyline points="5 12.5 9.8 17.3 19.5 7.5" />
    </template>
    <template v-else-if="name === 'edit'">
      <path d="M14.5 4.5l5 5L8 21H3v-5L14.5 4.5z" />
    </template>
    <template v-else-if="name === 'trash'">
      <polyline points="4 7 20 7" />
      <path d="M9 7V4.8A1.3 1.3 0 0 1 10.3 3.5h3.4A1.3 1.3 0 0 1 15 4.8V7" />
      <path d="M6.5 7l1 13a1.5 1.5 0 0 0 1.5 1.4h6a1.5 1.5 0 0 0 1.5-1.4l1-13" />
    </template>
    <template v-else-if="name === 'send'">
      <line x1="21" y1="3" x2="10.5" y2="13.5" />
      <polygon points="21 3 14.5 21 10.5 13.5 3 9.5 21 3" />
    </template>
    <template v-else-if="name === 'comment'">
      <path d="M21 11.5a8.5 8.5 0 0 1-8.5 8.5 8.6 8.6 0 0 1-3.8-.9L3 21l1.9-5.4A8.5 8.5 0 1 1 21 11.5z" />
    </template>
    <template v-else-if="name === 'external-link'">
      <path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6" />
      <polyline points="15 3 21 3 21 9" />
      <line x1="10" y1="14" x2="21" y2="3" />
    </template>
    <template v-else-if="name === 'chevron-right'">
      <polyline points="9 6 15 12 9 18" />
    </template>
    <template v-else-if="name === 'chevron-down'">
      <polyline points="6 9 12 15 18 9" />
    </template>
    <template v-else-if="name === 'arrow-left'">
      <line x1="19" y1="12" x2="5" y2="12" />
      <polyline points="11 6 5 12 11 18" />
    </template>
    <template v-else-if="name === 'eye'">
      <path d="M2.5 12s3.8-6.5 9.5-6.5S21.5 12 21.5 12s-3.8 6.5-9.5 6.5S2.5 12 2.5 12z" />
      <circle cx="12" cy="12" r="2.7" />
    </template>
    <template v-else>
      <circle cx="12" cy="12" r="4" />
    </template>
  </svg>
</template>

<script setup lang="ts">
export type HelixIconName =
  | 'sun'
  | 'moon'
  | 'user'
  | 'lock'
  | 'users'
  | 'settings'
  | 'activity'
  | 'chart'
  | 'workbench'
  | 'logout'
  | 'repo'
  | 'branch'
  | 'commit'
  | 'git-pr'
  | 'git-merge'
  | 'conflict'
  | 'sync'
  | 'refresh'
  | 'import'
  | 'folder'
  | 'folder-open'
  | 'file'
  | 'file-java'
  | 'file-config'
  | 'code'
  | 'diff'
  | 'terminal'
  | 'book'
  | 'issue'
  | 'task'
  | 'play'
  | 'target'
  | 'stop'
  | 'plus'
  | 'filter'
  | 'search'
  | 'cpu'
  | 'shield'
  | 'alert'
  | 'check-circle'
  | 'x-circle'
  | 'clock'
  | 'spinner'
  | 'spark'
  | 'download'
  | 'copy'
  | 'check'
  | 'edit'
  | 'trash'
  | 'send'
  | 'comment'
  | 'external-link'
  | 'chevron-right'
  | 'chevron-down'
  | 'arrow-left'
  | 'eye';

withDefaults(
  defineProps<{
    name: HelixIconName;
    size?: number;
    strokeWidth?: number;
    spin?: boolean;
  }>(),
  {
    size: 16,
    strokeWidth: 1.75,
    spin: false
  }
);
</script>
