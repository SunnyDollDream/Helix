<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 32 32"
    fill="none"
    xmlns="http://www.w3.org/2000/svg"
    aria-label="Helix"
    class="shrink-0 select-none"
  >
    <!-- ByteDance-inspired 4-bar geometric ascending dual-helix mark -->
    <rect x="3.5" y="13.5" width="4.5" height="13" rx="2.25" fill="#325AB4" />
    <rect x="10.3" y="8" width="4.5" height="18.5" rx="2.25" fill="#165DFF" />
    <rect x="17.1" y="11" width="4.5" height="15.5" rx="2.25" fill="#4080FF" />
    <rect x="23.9" y="5.5" width="4.5" height="21" rx="2.25" fill="#00C8D2" />
    <path
      d="M5.75 18.5C9.5 14 14.5 19.5 19.35 16.5C22.2 14.7 24.4 12.2 26.15 10.5"
      stroke="white"
      stroke-opacity="0.55"
      stroke-width="1.3"
      stroke-linecap="round"
    />
  </svg>
</template>

<script setup lang="ts">
withDefaults(
  defineProps<{
    size?: number;
  }>(),
  {
    size: 28
  }
);
</script>
