export interface DiffHunk {
  oldStart: number;
  oldCount: number;
  newStart: number;
  newCount: number;
  lines: string[];
}

export interface ParsedFileDiff {
  oldPath: string;
  newPath: string;
  path: string;
  isNew: boolean;
  isDeleted: boolean;
  addedLines: number;
  deletedLines: number;
  hunks: DiffHunk[];
  rawPatch: string;
}

const HUNK_HEADER_RE = /^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@/;

function stripPrefix(raw: string): string {
  const trimmed = raw.trim();
  if (trimmed === '/dev/null') return '/dev/null';
  if (trimmed.startsWith('a/') || trimmed.startsWith('b/')) {
    return trimmed.slice(2);
  }
  return trimmed;
}

/**
 * Splits a multi-file Git unified diff string into per-file structured diff objects.
 */
export function splitUnifiedDiffByFile(unifiedDiff?: string | null): Map<string, ParsedFileDiff> {
  const map = new Map<string, ParsedFileDiff>();
  if (!unifiedDiff || !unifiedDiff.trim()) {
    return map;
  }

  const normalized = unifiedDiff.replace(/\r\n/g, '\n');
  const rawSections = normalized.split(/(?=^diff --git )/m).filter((s) => s.trim().length > 0);

  for (const section of rawSections) {
    const lines = section.split('\n');
    let oldPath = '';
    let newPath = '';
    let isNew = false;
    let isDeleted = false;
    let addedLines = 0;
    let deletedLines = 0;
    const hunks: DiffHunk[] = [];

    let currentHunk: DiffHunk | null = null;

    for (const line of lines) {
      if (line.startsWith('diff --git ')) {
        const match = /^diff --git a\/(.+?) b\/(.+)$/.exec(line);
        if (match) {
          oldPath = match[1];
          newPath = match[2];
        }
        continue;
      }
      if (line.startsWith('new file mode')) {
        isNew = true;
        continue;
      }
      if (line.startsWith('deleted file mode')) {
        isDeleted = true;
        continue;
      }
      if (line.startsWith('--- ')) {
        oldPath = stripPrefix(line.slice(4));
        if (oldPath === '/dev/null') isNew = true;
        continue;
      }
      if (line.startsWith('+++ ')) {
        newPath = stripPrefix(line.slice(4));
        if (newPath === '/dev/null') isDeleted = true;
        continue;
      }
      const hunkMatch = HUNK_HEADER_RE.exec(line);
      if (hunkMatch) {
        currentHunk = {
          oldStart: Number(hunkMatch[1]),
          oldCount: hunkMatch[2] !== undefined ? Number(hunkMatch[2]) : 1,
          newStart: Number(hunkMatch[3]),
          newCount: hunkMatch[4] !== undefined ? Number(hunkMatch[4]) : 1,
          lines: []
        };
        hunks.push(currentHunk);
        continue;
      }
      if (currentHunk) {
        if (line.startsWith('+') && !line.startsWith('+++')) {
          addedLines++;
          currentHunk.lines.push(line);
        } else if (line.startsWith('-') && !line.startsWith('---')) {
          deletedLines++;
          currentHunk.lines.push(line);
        } else if (line.startsWith(' ')) {
          currentHunk.lines.push(line);
        } else if (line.startsWith('\\ No newline at end of file')) {
          // Ignore trailing no-newline marker during reconstruction
        }
      }
    }

    const effectivePath = newPath && newPath !== '/dev/null' ? newPath : oldPath;
    if (effectivePath) {
      map.set(effectivePath, {
        oldPath,
        newPath,
        path: effectivePath,
        isNew,
        isDeleted,
        addedLines,
        deletedLines,
        hunks,
        rawPatch: section.trimEnd()
      });
    }
  }

  return map;
}

/**
 * Reconstructs original & modified content for Monaco Side-by-Side DiffEditor.
 * Applies unified diff hunks onto baseline originalText when available, or gracefully
 * falls back to hunk-level reconstruction if baseline diverged or is unavailable.
 */
export function applyFileDiffToOriginal(
  originalText: string | null | undefined,
  fileDiff: ParsedFileDiff
): { original: string; modified: string } {
  if (fileDiff.isNew) {
    const added = fileDiff.hunks
      .flatMap((h) => h.lines)
      .filter((l) => l.startsWith('+') || l.startsWith(' '))
      .map((l) => l.slice(1));
    return {
      original: '',
      modified: added.join('\n')
    };
  }

  if (fileDiff.isDeleted) {
    if (originalText !== null && originalText !== undefined) {
      return { original: originalText.replace(/\r\n/g, '\n'), modified: '' };
    }
    const removed = fileDiff.hunks
      .flatMap((h) => h.lines)
      .filter((l) => l.startsWith('-') || l.startsWith(' '))
      .map((l) => l.slice(1));
    return { original: removed.join('\n'), modified: '' };
  }

  if (originalText !== null && originalText !== undefined && fileDiff.hunks.length > 0) {
    const normOrig = originalText.replace(/\r\n/g, '\n');
    const origLines = normOrig.split('\n');
    const result: string[] = [];
    let cursor = 0; // 0-based index into origLines
    let patchConsistent = true;

    for (const hunk of fileDiff.hunks) {
      const targetIdx = Math.max(0, hunk.oldStart - 1);
      if (targetIdx < cursor || targetIdx > origLines.length) {
        patchConsistent = false;
        break;
      }
      while (cursor < targetIdx) {
        result.push(origLines[cursor]);
        cursor++;
      }

      for (const hLine of hunk.lines) {
        const prefix = hLine[0];
        const body = hLine.slice(1);
        if (prefix === ' ') {
          if (cursor < origLines.length) {
            result.push(origLines[cursor]);
            cursor++;
          } else {
            result.push(body);
          }
        } else if (prefix === '-') {
          if (cursor < origLines.length) {
            cursor++;
          }
        } else if (prefix === '+') {
          result.push(body);
        }
      }
    }

    if (patchConsistent) {
      while (cursor < origLines.length) {
        result.push(origLines[cursor]);
        cursor++;
      }
      return {
        original: normOrig,
        modified: result.join('\n')
      };
    }
  }

  // Hunk-only fallback when baseline file content was not available or diverged
  const fallbackOrig: string[] = [];
  const fallbackMod: string[] = [];
  fileDiff.hunks.forEach((hunk, idx) => {
    if (idx > 0) {
      const sep = `// ... line ${hunk.oldStart} ...`;
      fallbackOrig.push(sep);
      fallbackMod.push(sep);
    }
    for (const hLine of hunk.lines) {
      const prefix = hLine[0];
      const body = hLine.slice(1);
      if (prefix === ' ') {
        fallbackOrig.push(body);
        fallbackMod.push(body);
      } else if (prefix === '-') {
        fallbackOrig.push(body);
      } else if (prefix === '+') {
        fallbackMod.push(body);
      }
    }
  });
  return {
    original: fallbackOrig.join('\n'),
    modified: fallbackMod.join('\n')
  };
}
