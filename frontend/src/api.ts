// 合流 AI 前端 API 客户端（TypeScript 版）。
// 开发服务器和同源部署默认使用 /api/v1；file:// 打开页面时自动使用离线演示数据。

export class ApiException extends Error {
  status?: number;
  constructor(message: string, status?: number) {
    super(message);
    this.name = 'ApiException';
    this.status = status;
  }
}

export interface StreamHandlers {
  onEvent?: (event: string, data: string) => void;
}

declare global {
  interface Window {
    HELIU_API_BASE?: string;
    HELIU_WORKSPACE_ID?: string;
    HeliuApi?: typeof HeliuApi;
  }
}

// 支持地址栏 ?api=... 传参：登录页跳转到 app.html?api=... 后，主应用此前不会读取
// 该参数，导致登录成功却仍走离线演示。这里在模块加载时把 URL 里的 api 回填一次。
(function resolveApiBase() {
  try {
    const fromUrl = new URLSearchParams(window.location.search).get('api');
    const configured = fromUrl || window.HELIU_API_BASE || '';
    const inferred = window.location.protocol === 'http:' || window.location.protocol === 'https:'
      ? '/api/v1'
      : '';
    window.HELIU_API_BASE = String(configured || inferred).replace(/\/+$/, '');
  } catch (e) {
    window.HELIU_API_BASE = '';
  }
})();

function base(): string {
  return String(window.HELIU_API_BASE || '').replace(/\/+$/, '');
}

function enabled(): boolean {
  return !!base() && typeof window.fetch === 'function';
}

function headers(): Record<string, string> {
  return {
    'Content-Type': 'application/json',
    'X-Workspace-Id': window.HELIU_WORKSPACE_ID || 'ws-demo'
  };
}

function token(): string {
  try {
    return sessionStorage.getItem('heliu_token') || '';
  } catch {
    return '';
  }
}

function authHeaders(): Record<string, string> {
  const h = headers();
  const t = token();
  if (t) h['Authorization'] = 'Bearer ' + t;
  return h;
}

function websocket(path: string): string {
  if (!enabled() || !path) return '';
  const endpoint = new URL(path, window.location.origin);
  const api = new URL(base(), window.location.origin);
  api.protocol = api.protocol === 'https:' ? 'wss:' : 'ws:';
  api.pathname = api.pathname.replace(/\/api\/v1\/?$/, '');
  api.pathname = api.pathname.replace(/\/$/, '') + endpoint.pathname;
  api.search = endpoint.search;
  const accessToken = token();
  if (accessToken) api.searchParams.set('access_token', accessToken);
  return api.toString();
}

function unwrap(response: Response): Promise<any> {
  return response.json().catch(() => null).then((payload: any) => {
    if (!response.ok || (payload && payload.success === false)) {
      const message = (payload && payload.message) || ('请求失败 HTTP ' + response.status);
      throw new ApiException(message, response.status);
    }
    return payload ? payload.data : null;
  });
}

function request(method: string, path: string, body?: unknown): Promise<any> {
  if (!enabled()) return Promise.reject(new ApiException('后端未配置'));
  const options: RequestInit = { method, headers: authHeaders() };
  if (body !== undefined) options.body = JSON.stringify(body);
  return fetch(base() + path, options).then(unwrap);
}

// 文件上传：使用 multipart/form-data，不能手工设置 Content-Type，交给浏览器生成 boundary。
function upload(path: string, formData: FormData): Promise<any> {
  if (!enabled()) return Promise.reject(new ApiException('后端未配置'));
  const h: Record<string, string> = { 'X-Workspace-Id': window.HELIU_WORKSPACE_ID || 'ws-demo' };
  const t = token();
  if (t) h['Authorization'] = 'Bearer ' + t;
  return fetch(base() + path, { method: 'POST', headers: h, body: formData }).then(unwrap);
}

// 读取 text/event-stream 响应（文档问答等接口使用 SSE）。
// handlers.onEvent(event, data) 会在每个事件到达时被调用。
function streamRequest(method: string, path: string, body: unknown, handlers: StreamHandlers): Promise<void> {
  if (!enabled()) return Promise.reject(new ApiException('后端未配置'));
  return fetch(base() + path, { method, headers: authHeaders(), body: JSON.stringify(body) }).then((response: Response) => {
    if (!response.ok || !response.body) throw new ApiException('请求失败 HTTP ' + response.status);
    const reader = response.body.getReader();
    const decoder = new TextDecoder('utf-8');
    let buffer = '';
    function pump(): Promise<any> {
      return reader.read().then((result: ReadableStreamReadResult<Uint8Array>) => {
        if (result.done) return null;
        buffer += decoder.decode(result.value, { stream: true });
        const blocks = buffer.split('\n\n');
        buffer = blocks.pop() || '';
        blocks.forEach((block: string) => {
          let event = 'message';
          let data = '';
          block.split('\n').forEach((line: string) => {
            if (line.indexOf('event:') === 0) event = line.slice(6).trim();
            else if (line.indexOf('data:') === 0) data += line.slice(5).trim();
          });
          if (handlers && handlers.onEvent) handlers.onEvent(event, data);
        });
        return pump();
      });
    }
    return pump();
  });
}

export const HeliuApi = {
  enabled,
  base,
  get: (path: string) => request('GET', path),
  post: (path: string, body?: unknown) => request('POST', path, body),
  patch: (path: string, body?: unknown) => request('PATCH', path, body),
  del: (path: string) => request('DELETE', path),
  postPcm(path: string, pcm: Blob) {
    return fetch(base() + path, {method: 'POST', headers: {...authHeaders(), 'Content-Type': 'application/octet-stream'}, body: pcm}).then(unwrap);
  },
  async download(path: string): Promise<Blob> {
    const response = await fetch(base() + path, { headers: authHeaders(), cache: 'no-store' });
    if (!response.ok) throw new ApiException('无法加载会议原声 HTTP ' + response.status, response.status);
    return response.blob();
  },
  upload: (path: string, formData: FormData) => upload(path, formData),
  stream: (path: string, body: unknown, handlers: StreamHandlers) => streamRequest('POST', path, body, handlers),
  ws: (path: string) => websocket(path)
};

window.HeliuApi = HeliuApi;
