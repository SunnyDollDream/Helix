<template>
  <div class="flex h-full min-h-0 flex-col bg-hx-canvas">
    <!-- Top File & Diff Mode Toolbar -->
    <div
      class="flex flex-wrap items-center justify-between gap-2 border-b border-hx-border bg-hx-surface px-3 py-2"
    >
      <div class="flex min-w-0 flex-1 items-center gap-2">
        <el-select
          v-if="fileOptions.length > 0"
          :model-value="activeFile"
          size="small"
          filterable
          class="w-[320px] max-w-full"
          placeholder="选择变更或源码文件"
          @change="(val: string) => emit('update:activeFile', val)"
        >
          <el-option v-for="fp in fileOptions" :key="fp" :label="fp" :value="fp">
            <div class="flex items-center justify-between gap-2">
              <span class="truncate font-mono text-[12px]">{{ fp }}</span>
              <span
                v-if="parsedDiffMap.has(fp)"
                class="shrink-0 rounded bg-[var(--hx-warning-soft)] px-1 text-[10px] font-mono text-[var(--hx-warning)]"
              >
                +{{ parsedDiffMap.get(fp)?.addedLines }} / -{{ parsedDiffMap.get(fp)?.deletedLines }}
              </span>
            </div>
          </el-option>
        </el-select>
        <span v-else class="text-[12px] text-hx-t3">
          暂无变更文件，可从左侧文件树选择文件查看源码
        </span>

        <el-select
          v-if="taskStore.snapshots.length > 0"
          v-model="selectedRound"
          size="small"
          class="w-[140px]"
        >
          <el-option label="最新工作区 Diff" :value="-1" />
          <el-option
            v-for="snap in taskStore.snapshots"
            :key="snap.id"
            :label="`第 ${snap.roundNo} 轮快照`"
            :value="snap.roundNo"
          />
        </el-select>
      </div>

      <!-- View Mode Segmented Switch -->
      <div class="flex items-center gap-1 rounded-md border border-hx-border bg-hx-subtle p-0.5 text-[11.5px]">
        <button
          type="button"
          class="rounded px-2 py-0.5 font-medium transition-colors"
          :class="
            viewMode === 'side-by-side'
              ? 'bg-hx-surface text-hx-brand shadow-sm'
              : 'text-hx-t2 hover:text-hx-t1'
          "
          @click="viewMode = 'side-by-side'"
        >
          并排 Diff
        </button>
        <button
          type="button"
          class="rounded px-2 py-0.5 font-medium transition-colors"
          :class="
            viewMode === 'inline'
              ? 'bg-hx-surface text-hx-brand shadow-sm'
              : 'text-hx-t2 hover:text-hx-t1'
          "
          @click="viewMode = 'inline'"
        >
          行内 Diff
        </button>
        <button
          type="button"
          class="rounded px-2 py-0.5 font-medium transition-colors"
          :class="
            viewMode === 'source'
              ? 'bg-hx-surface text-hx-brand shadow-sm'
              : 'text-hx-t2 hover:text-hx-t1'
          "
          @click="viewMode = 'source'"
        >
          源码视图
        </button>
        <button
          type="button"
          class="rounded px-2 py-0.5 font-medium transition-colors"
          :class="
            viewMode === 'raw'
              ? 'bg-hx-surface text-hx-brand shadow-sm'
              : 'text-hx-t2 hover:text-hx-t1'
          "
          @click="viewMode = 'raw'"
        >
          原始 Patch
        </button>
      </div>
    </div>

    <!-- Suspect Root-Cause Evidence Banner (if current file has diagnosis evidence) -->
    <div
      v-if="currentFileEvidences.length > 0 && viewMode !== 'raw'"
      class="flex flex-wrap items-center gap-2 border-b border-[var(--hx-danger)]/25 bg-[var(--hx-danger-soft)] px-3 py-1.5 text-[11.5px] text-[var(--hx-danger)]"
    >
      <HelixIcon name="target" :size="13" />
      <span class="font-medium">诊断根因高亮行：</span>
      <span
        v-for="(ev, idx) in currentFileEvidences"
        :key="idx"
        class="rounded bg-hx-surface/80 px-1.5 py-0.5 font-mono text-[11px] text-hx-t1"
      >
        L{{ ev.startLine }}-L{{ ev.endLine }} · {{ ev.reason }}
      </span>
    </div>

    <!-- Main Editor / Raw Patch Container -->
    <div class="relative min-h-0 flex-1">
      <div
        v-if="loadingFile"
        class="absolute inset-0 z-10 flex items-center justify-center bg-hx-canvas/70 text-[12.5px] text-hx-t2"
      >
        <HelixIcon name="spinner" :size="16" spin class="mr-2" />
        <span>加载源码与 Diff 中...</span>
      </div>

      <div
        v-if="viewMode === 'raw'"
        class="h-full overflow-auto bg-hx-surface p-4 font-mono text-[12px] leading-relaxed"
      >
        <pre v-if="effectiveUnifiedDiff" class="whitespace-pre-wrap text-hx-t1">{{ effectiveUnifiedDiff }}</pre>
        <div v-else class="py-12 text-center text-hx-t3">当前任务暂无 Unified Diff 补丁</div>
      </div>

      <div
        v-else-if="!activeFile"
        class="flex h-full flex-col items-center justify-center gap-2 text-[13px] text-hx-t3"
      >
        <HelixIcon name="diff" :size="32" class="text-hx-border-strong" />
        <span>选择左侧文件或等待 Agent 修改源码后查看 Side-by-Side Diff</span>
      </div>

      <div v-show="viewMode !== 'raw' && activeFile" ref="editorHost" class="h-full w-full" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import * as monaco from 'monaco-editor';
import editorWorker from 'monaco-editor/esm/vs/editor/editor.worker?worker';
import { useRepoStore } from '@/stores/repo';
import { useTaskStore } from '@/stores/task';
import { useThemeStore } from '@/stores/theme';
import { applyFileDiffToOriginal, splitUnifiedDiffByFile } from '@/utils/diffParser';
import { detectMonacoLanguage } from '@/utils/format';
import HelixIcon from '@/components/icons/HelixIcon.vue';

// Configure Vite worker environment once for Monaco Editor
const globalScope = self as unknown as {
  MonacoEnvironment?: { getWorker: (_moduleId: string, label: string) => Worker };
};
if (!globalScope.MonacoEnvironment) {
  globalScope.MonacoEnvironment = {
    getWorker() {
      return new editorWorker();
    }
  };
}

const props = defineProps<{
  activeFile: string;
  revealLine?: number;
}>();

const emit = defineEmits<{
  (e: 'update:activeFile', path: string): void;
}>();

const repoStore = useRepoStore();
const taskStore = useTaskStore();
const themeStore = useThemeStore();

const editorHost = ref<HTMLElement | null>(null);
const viewMode = ref<'side-by-side' | 'inline' | 'source' | 'raw'>('side-by-side');
const selectedRound = ref<number>(-1);
const loadingFile = ref(false);

let diffEditor: monaco.editor.IStandaloneDiffEditor | null = null;
let codeEditor: monaco.editor.IStandaloneCodeEditor | null = null;
let originalModel: monaco.editor.ITextModel | null = null;
let modifiedModel: monaco.editor.ITextModel | null = null;
let sourceModel: monaco.editor.ITextModel | null = null;
let suspectDecorations: monaco.editor.IEditorDecorationsCollection | null = null;

const effectiveUnifiedDiff = computed(() => {
  if (selectedRound.value > 0) {
    const snap = taskStore.snapshots.find((s) => s.roundNo === selectedRound.value);
    if (snap?.diffContent) return snap.diffContent;
  }
  return taskStore.diffResult?.unifiedDiff || taskStore.latestSnapshot?.diffContent || '';
});

const parsedDiffMap = computed(() => splitUnifiedDiffByFile(effectiveUnifiedDiff.value));

const fileOptions = computed(() => {
  const set = new Set<string>();
  for (const fp of parsedDiffMap.value.keys()) {
    set.add(fp);
  }
  for (const fp of taskStore.changedFiles) {
    set.add(fp);
  }
  if (props.activeFile) {
    set.add(props.activeFile);
  }
  return Array.from(set);
});

const currentFileEvidences = computed(() => {
  const list = taskStore.currentTask?.diagnosis?.evidences || [];
  if (!props.activeFile) return [];
  return list.filter(
    (e) =>
      e.filePath === props.activeFile ||
      e.filePath.endsWith(`/${props.activeFile}`) ||
      props.activeFile.endsWith(`/${e.filePath}`)
  );
});

function disposeEditors() {
  if (suspectDecorations) {
    suspectDecorations.clear();
    suspectDecorations = null;
  }
  if (diffEditor) {
    diffEditor.setModel(null);
    diffEditor.dispose();
    diffEditor = null;
  }
  if (codeEditor) {
    codeEditor.dispose();
    codeEditor = null;
  }
  originalModel?.dispose();
  originalModel = null;
  modifiedModel?.dispose();
  modifiedModel = null;
  sourceModel?.dispose();
  sourceModel = null;
}

async function renderEditor() {
  if (viewMode.value === 'raw' || !props.activeFile || !editorHost.value) {
    return;
  }

  loadingFile.value = true;
  try {
    const repoId = taskStore.currentTask?.repoId || repoStore.currentRepoId;
    const fileDiff = parsedDiffMap.value.get(props.activeFile);
    let baselineText: string | null = null;

    if (repoId && (!fileDiff || !fileDiff.isNew)) {
      try {
        const res = await repoStore.readFile(repoId, props.activeFile);
        baselineText = res.content;
      } catch {
        baselineText = null;
      }
    }

    const lang = detectMonacoLanguage(props.activeFile);
    const theme = themeStore.isDark ? 'vs-dark' : 'vs';
    monaco.editor.setTheme(theme);

    await nextTick();
    if (!editorHost.value) return;

    const shouldRenderDiff =
      (viewMode.value === 'side-by-side' || viewMode.value === 'inline') && Boolean(fileDiff);

    disposeEditors();

    if (shouldRenderDiff && fileDiff) {
      const { original, modified } = applyFileDiffToOriginal(baselineText, fileDiff);
      originalModel = monaco.editor.createModel(original, lang);
      modifiedModel = monaco.editor.createModel(modified, lang);

      diffEditor = monaco.editor.createDiffEditor(editorHost.value, {
        readOnly: true,
        automaticLayout: true,
        renderSideBySide: viewMode.value === 'side-by-side',
        minimap: { enabled: false },
        fontSize: 13,
        lineHeight: 20,
        fontFamily: "'JetBrains Mono', Consolas, monospace",
        scrollBeyondLastLine: false,
        theme
      });
      diffEditor.setModel({ original: originalModel, modified: modifiedModel });

      if (props.revealLine && props.revealLine > 1) {
        diffEditor.getOriginalEditor().revealLineInCenter(props.revealLine);
      }
    } else {
      const text =
        baselineText ??
        (fileDiff ? applyFileDiffToOriginal(null, fileDiff).modified : '// 无法加载该文件内容');
      sourceModel = monaco.editor.createModel(text, lang);
      codeEditor = monaco.editor.create(editorHost.value, {
        model: sourceModel,
        readOnly: true,
        automaticLayout: true,
        minimap: { enabled: false },
        fontSize: 13,
        lineHeight: 20,
        fontFamily: "'JetBrains Mono', Consolas, monospace",
        scrollBeyondLastLine: false,
        theme
      });

      if (currentFileEvidences.value.length > 0) {
        suspectDecorations = codeEditor.createDecorationsCollection(
          currentFileEvidences.value.map((ev) => ({
            range: new monaco.Range(
              Math.max(1, ev.startLine),
              1,
              Math.max(ev.startLine, ev.endLine),
              1
            ),
            options: {
              isWholeLine: true,
              className: 'hx-suspect-line',
              linesDecorationsClassName: 'hx-suspect-gutter',
              hoverMessage: { value: `**根因证据**: ${ev.reason}` }
            }
          }))
        );
      }

      if (props.revealLine && props.revealLine > 0) {
        codeEditor.revealLineInCenter(props.revealLine);
      }
    }
  } finally {
    loadingFile.value = false;
  }
}

watch(
  () => [props.activeFile, props.revealLine, viewMode.value, selectedRound.value, effectiveUnifiedDiff.value],
  () => {
    renderEditor();
  }
);

watch(
  () => themeStore.isDark,
  (isDark) => {
    monaco.editor.setTheme(isDark ? 'vs-dark' : 'vs');
  }
);

onMounted(() => {
  if (props.activeFile) {
    renderEditor();
  }
});

onBeforeUnmount(() => {
  disposeEditors();
});
</script>
