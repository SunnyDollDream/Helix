import type { CommonResult } from '@/types/api';

const TOKEN_STORAGE_KEY = 'helix_jwt_token';

export class ApiError extends Error {
  code: string;
  status: number;
  data: unknown;

  constructor(code: string, message: string, status: number, data?: unknown) {
    super(message);
    this.name = 'ApiError';
    this.code = code;
    this.status = status;
    this.data = data;
  }
}

export function getStoredToken(): string {
  try {
    return localStorage.getItem(TOKEN_STORAGE_KEY) || '';
  } catch {
    return '';
  }
}

export function setStoredToken(token: string): void {
  try {
    if (token) {
      localStorage.setItem(TOKEN_STORAGE_KEY, token);
    } else {
      localStorage.removeItem(TOKEN_STORAGE_KEY);
    }
  } catch {
    // Ignore storage errors
  }
}

let unauthorizedHandler: (() => void) | null = null;

export function registerUnauthorizedHandler(fn: () => void): void {
  unauthorizedHandler = fn;
}

function handleAuthRejection(code: string, status: number): void {
  if (status === 401 || code === 'D0400' || code === 'D0500') {
    setStoredToken('');
    if (unauthorizedHandler) {
      unauthorizedHandler();
    }
  }
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE' | 'PATCH';
  body?: unknown;
  params?: Record<string, string | number | boolean | null | undefined>;
  skipAuthRedirect?: boolean;
}

export function buildQueryUrl(
  path: string,
  params?: Record<string, string | number | boolean | null | undefined>
): string {
  if (!params) return path;
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') {
      search.append(key, String(value));
    }
  }
  const qs = search.toString();
  return qs ? `${path}?${qs}` : path;
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', body, params, skipAuthRedirect = false } = options;
  const url = buildQueryUrl(path, params);
  const headers: Record<string, string> = {
    Accept: 'application/json'
  };

  const token = getStoredToken();
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  let encodedBody: string | undefined;
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    encodedBody = JSON.stringify(body);
  }

  const response = await fetch(url, {
    method,
    headers,
    body: encodedBody
  });

  const text = await response.text();
  let parsed: CommonResult<T> | null = null;
  if (text) {
    try {
      parsed = JSON.parse(text) as CommonResult<T>;
    } catch {
      parsed = null;
    }
  }

  if (!response.ok) {
    const code = parsed?.code || `HTTP_${response.status}`;
    const message = parsed?.message || `请求失败 (${response.status})`;
    if (!skipAuthRedirect) {
      handleAuthRejection(code, response.status);
    }
    throw new ApiError(code, message, response.status, parsed?.data);
  }

  if (parsed && parsed.code !== '00000') {
    if (!skipAuthRedirect) {
      handleAuthRejection(parsed.code, response.status);
    }
    throw new ApiError(parsed.code, parsed.message || '请求失败', response.status, parsed.data);
  }

  return (parsed ? parsed.data : undefined) as T;
}

export async function downloadBlob(
  path: string,
  options: {
    method?: 'GET' | 'POST';
    params?: Record<string, string | number | boolean | null | undefined>;
    fallbackFilename: string;
  }
): Promise<string> {
  const url = buildQueryUrl(path, options.params);
  const headers: Record<string, string> = {};
  const token = getStoredToken();
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  const response = await fetch(url, {
    method: options.method ?? 'GET',
    headers
  });

  if (!response.ok) {
    const text = await response.text();
    let msg = `文件导出失败 (${response.status})`;
    let code = `HTTP_${response.status}`;
    try {
      const parsed = JSON.parse(text) as CommonResult<unknown>;
      if (parsed.message) msg = parsed.message;
      if (parsed.code) code = parsed.code;
    } catch {
      // keep default msg
    }
    handleAuthRejection(code, response.status);
    throw new ApiError(code, msg, response.status);
  }

  const disposition = response.headers.get('Content-Disposition') || '';
  let filename = options.fallbackFilename;
  const utf8Match = /filename\*=UTF-8''([^;]+)/i.exec(disposition);
  const asciiMatch = /filename="?([^";]+)"?/i.exec(disposition);
  if (utf8Match && utf8Match[1]) {
    filename = decodeURIComponent(utf8Match[1]);
  } else if (asciiMatch && asciiMatch[1]) {
    filename = asciiMatch[1];
  }

  const blob = await response.blob();
  const objectUrl = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = objectUrl;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(objectUrl);
  return filename;
}
