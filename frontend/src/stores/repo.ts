import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { repoApi } from '@/api/endpoints';
import type {
  FileContentResult,
  FileTreeNodeResult,
  IssueItemResult,
  KeywordMappingResult,
  RepoIndexSummaryResult,
  RepoSummaryResult
} from '@/types/api';

const LAST_REPO_KEY = 'helix_last_repo_id';

export const useRepoStore = defineStore('repo', () => {
  const repos = ref<RepoSummaryResult[]>([]);
  const currentRepoId = ref<number | null>(null);
  const fileTree = ref<FileTreeNodeResult[]>([]);
  const issues = ref<IssueItemResult[]>([]);
  const issueStateFilter = ref<'open' | 'closed' | 'all'>('open');
  const glossary = ref<KeywordMappingResult[]>([]);

  const loadingRepos = ref(false);
  const loadingTree = ref(false);
  const loadingIssues = ref(false);
  const syncingIssues = ref(false);
  const loadingGlossary = ref(false);
  const reindexing = ref(false);

  const fileCache = ref<Map<string, FileContentResult>>(new Map());

  const currentRepo = computed(
    () => repos.value.find((r) => r.id === currentRepoId.value) || null
  );

  async function fetchRepos(autoSelect = true): Promise<RepoSummaryResult[]> {
    loadingRepos.value = true;
    try {
      const list = await repoApi.list();
      repos.value = list;
      if (autoSelect && list.length > 0) {
        const savedId = Number(localStorage.getItem(LAST_REPO_KEY) || 0);
        const target =
          list.find((r) => r.id === currentRepoId.value) ||
          list.find((r) => r.id === savedId) ||
          list[0];
        if (target && target.id !== currentRepoId.value) {
          await selectRepo(target.id);
        }
      } else if (list.length === 0) {
        currentRepoId.value = null;
        fileTree.value = [];
        issues.value = [];
        glossary.value = [];
      }
      return list;
    } finally {
      loadingRepos.value = false;
    }
  }

  async function selectRepo(repoId: number): Promise<void> {
    currentRepoId.value = repoId;
    fileCache.value.clear();
    try {
      localStorage.setItem(LAST_REPO_KEY, String(repoId));
    } catch {
      // Ignore storage failures
    }
    await Promise.all([fetchFileTree(repoId), fetchIssues(repoId), fetchGlossary(repoId)]);
  }

  async function importRepo(payload: {
    repoUrl: string;
    name?: string;
    branch?: string;
    platformType?: string;
  }): Promise<RepoSummaryResult> {
    const created = await repoApi.importRepo(payload);
    await fetchRepos(false);
    await selectRepo(created.id);
    return created;
  }

  async function reindexRepo(repoId: number): Promise<RepoIndexSummaryResult> {
    reindexing.value = true;
    try {
      const summary = await repoApi.reindex(repoId);
      await fetchRepos(false);
      if (currentRepoId.value === repoId) {
        fileCache.value.clear();
        await fetchFileTree(repoId);
      }
      return summary;
    } finally {
      reindexing.value = false;
    }
  }

  async function deleteRepo(repoId: number): Promise<void> {
    await repoApi.remove(repoId);
    if (currentRepoId.value === repoId) {
      currentRepoId.value = null;
    }
    await fetchRepos(true);
  }

  async function fetchFileTree(repoId?: number): Promise<void> {
    const id = repoId ?? currentRepoId.value;
    if (!id) return;
    loadingTree.value = true;
    try {
      fileTree.value = await repoApi.getFileTree(id);
    } catch {
      fileTree.value = [];
    } finally {
      loadingTree.value = false;
    }
  }

  async function readFile(repoId: number, path: string, force = false): Promise<FileContentResult> {
    const cacheKey = `${repoId}::${path}`;
    if (!force && fileCache.value.has(cacheKey)) {
      return fileCache.value.get(cacheKey)!;
    }
    const content = await repoApi.readFile(repoId, path);
    fileCache.value.set(cacheKey, content);
    return content;
  }

  async function fetchIssues(repoId?: number, state?: 'open' | 'closed' | 'all'): Promise<void> {
    const id = repoId ?? currentRepoId.value;
    if (!id) return;
    if (state) issueStateFilter.value = state;
    loadingIssues.value = true;
    try {
      issues.value = await repoApi.listIssues(id, issueStateFilter.value);
    } catch {
      issues.value = [];
    } finally {
      loadingIssues.value = false;
    }
  }

  async function syncIssues(repoId?: number): Promise<void> {
    const id = repoId ?? currentRepoId.value;
    if (!id) return;
    syncingIssues.value = true;
    try {
      await repoApi.syncIssues(id);
      await fetchIssues(id);
    } finally {
      syncingIssues.value = false;
    }
  }

  async function fetchGlossary(repoId?: number): Promise<void> {
    const id = repoId ?? currentRepoId.value;
    if (!id) return;
    loadingGlossary.value = true;
    try {
      glossary.value = await repoApi.listGlossary(id);
    } catch {
      glossary.value = [];
    } finally {
      loadingGlossary.value = false;
    }
  }

  async function createGlossary(keywords: string[], identifiers: string[]): Promise<void> {
    if (!currentRepoId.value) return;
    await repoApi.createGlossary(currentRepoId.value, { keywords, identifiers });
    await fetchGlossary(currentRepoId.value);
  }

  async function updateGlossary(
    mappingId: number,
    keywords: string[],
    identifiers: string[]
  ): Promise<void> {
    if (!currentRepoId.value) return;
    await repoApi.updateGlossary(currentRepoId.value, mappingId, { keywords, identifiers });
    await fetchGlossary(currentRepoId.value);
  }

  async function deleteGlossary(mappingId: number): Promise<void> {
    if (!currentRepoId.value) return;
    await repoApi.deleteGlossary(currentRepoId.value, mappingId);
    await fetchGlossary(currentRepoId.value);
  }

  return {
    repos,
    currentRepoId,
    currentRepo,
    fileTree,
    issues,
    issueStateFilter,
    glossary,
    loadingRepos,
    loadingTree,
    loadingIssues,
    syncingIssues,
    loadingGlossary,
    reindexing,
    fetchRepos,
    selectRepo,
    importRepo,
    reindexRepo,
    deleteRepo,
    fetchFileTree,
    readFile,
    fetchIssues,
    syncIssues,
    fetchGlossary,
    createGlossary,
    updateGlossary,
    deleteGlossary
  };
});
