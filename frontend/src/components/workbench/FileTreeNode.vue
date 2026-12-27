<template>
  <div>
    <button
      type="button"
      class="group flex w-full items-center gap-1.5 rounded-md px-1.5 py-1 text-left text-[12.5px] transition-colors hover:bg-hx-subtle"
      :class="
        selectedPath === node.path
          ? 'bg-hx-brand-soft font-medium text-hx-brand'
          : 'text-hx-t2 hover:text-hx-t1'
      "
      :style="{ paddingLeft: `${depth * 14 + 6}px` }"
      @click="handleClick"
    >
      <span v-if="node.directory" class="text-hx-t3">
        <HelixIcon :name="expanded ? 'chevron-down' : 'chevron-right'" :size="12" />
      </span>
      <span v-else class="w-3 shrink-0" />

      <HelixIcon
        :name="iconName"
        :size="14"
        :class="iconColorClass"
      />

      <span class="min-w-0 flex-1 truncate font-mono text-[12px]">{{ node.name }}</span>

      <span
        v-if="!node.directory && isChanged"
        class="shrink-0 rounded bg-[var(--hx-warning-soft)] px-1 py-0.2 font-mono text-[10px] font-semibold text-[var(--hx-warning)]"
        title="当前任务已修改此文件"
      >
        M
      </span>
    </button>

    <div v-if="node.directory && expanded && node.children?.length">
      <FileTreeNode
        v-for="child in node.children"
        :key="child.path"
        :node="child"
        :depth="depth + 1"
        :changed-set="changedSet"
        :selected-path="selectedPath"
        :force-expand="forceExpand"
        @select-file="emit('select-file', $event)"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { FileTreeNodeResult } from '@/types/api';
import HelixIcon, { type HelixIconName } from '@/components/icons/HelixIcon.vue';

defineOptions({ name: 'FileTreeNode' });

const props = withDefaults(
  defineProps<{
    node: FileTreeNodeResult;
    depth?: number;
    changedSet: Set<string>;
    selectedPath: string;
    forceExpand?: boolean;
  }>(),
  {
    depth: 0,
    forceExpand: false
  }
);

const emit = defineEmits<{
  (e: 'select-file', path: string): void;
}>();

const expanded = ref(props.depth < 2 || props.forceExpand);

watch(
  () => props.forceExpand,
  (val) => {
    if (val) expanded.value = true;
  }
);

const isChanged = computed(() => props.changedSet.has(props.node.path));

const iconName = computed<HelixIconName>(() => {
  if (props.node.directory) {
    return expanded.value ? 'folder-open' : 'folder';
  }
  const lower = props.node.name.toLowerCase();
  if (lower.endsWith('.java')) return 'file-java';
  if (lower.endsWith('.xml') || lower.endsWith('.yml') || lower.endsWith('.yaml') || lower.endsWith('.json')) {
    return 'file-config';
  }
  return 'file';
});

const iconColorClass = computed(() => {
  if (props.node.directory) return 'text-hx-brand';
  if (props.node.name.endsWith('.java')) return 'text-[var(--hx-warning)]';
  return 'text-hx-t3';
});

function handleClick() {
  if (props.node.directory) {
    expanded.value = !expanded.value;
  } else {
    emit('select-file', props.node.path);
  }
}
</script>
