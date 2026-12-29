'use strict';

const { WebsiteVerification, ORIGIN, PARTITION, allowVerification } = require('./website-verification');
const REDIRECTS = new Set([301, 302, 303, 307, 308]);

// 与官网菜单中的音源统一使用网站当前的请求流程。
// WebContentsView 不挂到任何窗口，因此不会产生任务栏或 Alt+Tab 项。
// 不向远程页面注入 preload、IPC 或 Node 权限。
class WebsiteApi {
  constructor({ WebContentsView, BrowserWindow, session }) {
    this.WebContentsView = WebContentsView;
    this.session = session;
    this.view = null;
    this.pending = null;
    this.files = new Set();
    this.tail = Promise.resolve();
    this.timer = null;
    this.closed = false;
    this.isolated = null;
    this.verification = new WebsiteVerification(BrowserWindow);
  }

  get verificationState() {
    return this.verification.active ? 'verifying' : this.verification.state;
  }

  verify(parent) {
    if (this.closed) return Promise.reject(Error('网页版解析已关闭'));
    return this.verification.open(parent, this.partition());
  }

  partition() {
    if (this.isolated) return this.isolated;
    const isolated = this.session.fromPartition(PARTITION);
    isolated.on('will-download', event => event.preventDefault());
    isolated.setPermissionRequestHandler((_wc, _permission, callback) => callback(false));
    isolated.setPermissionCheckHandler(() => false);
    isolated.webRequest.onResponseStarted(details => {
      if (this.verification.owns(details.webContentsId) || (this.view && this.view.webContents.id === details.webContentsId))
        this.verification.observe(details);
    });
    isolated.webRequest.onBeforeRedirect(details => {
      // Electron 45 的 fetch 在手动跳转时会拒绝 Promise，目标地址只在此事件中可用。
      if (details.webContentsId != null || !REDIRECTS.has(details.statusCode)) return;
      const file = [...this.files].find(item => item.id === details.id && item.href === details.url);
      if (file) file.location = details.redirectURL;
    });
    isolated.webRequest.onBeforeRequest((details, callback) => {
      const url = URL.parse(details.url);
      if (this.verification.owns(details.webContentsId)) {
        return callback({ cancel: !allowVerification(url, details.resourceType) });
      }
      // 只允许主进程正在请求的同站文件，网页和子框架不能借用这个权限。
      if (details.webContentsId == null && details.method === 'GET' && url?.origin === ORIGIN) {
        const file = [...this.files].find(item => item.id == null && item.href === url.href);
        if (file) file.id = details.id;
        return callback({ cancel: !file });
      }
      let allowed = false;
      if (this.view && details.webContentsId === this.view.webContents.id && url?.origin === ORIGIN) {
        if (url.pathname === '/api.php') {
          const pending = this.pending;
          allowed = !!pending && !pending.sent && Object.entries(pending.params)
            .every(([key, value]) => url.searchParams.get(key) === String(value));
          if (allowed) pending.sent = true;
        } else {
          // 页面初始化的搜索、封面、媒体、第三方请求全部阻断；只加载脚本及签名所需时间接口。
          allowed = (details.resourceType === 'mainFrame' && url.pathname === '/') ||
            (details.resourceType === 'script' && url.pathname.startsWith('/js/')) || url.pathname === '/time';
        }
      }
      callback({ cancel: !allowed });
    });
    this.isolated = isolated;
    return isolated;
  }

  async fetchFile(address, options, nativeFetch) {
    let url = new URL(address);
    // 站外文件使用原有请求方式，官网会话始终留在自己的分区。
    if (url.origin !== ORIGIN) return nativeFetch(address, options);
    const headers = { ...options.headers };
    delete headers['User-Agent'];
    for (let redirects = 0; redirects <= 3; redirects++) {
      this.verification.check();
      url.hash = '';
      const file = { href: url.href };
      this.files.add(file);
      let response;
      try {
        response = await this.partition().fetch(file.href, {
          ...options, headers, credentials: 'include', redirect: 'manual',
        });
      } catch (err) {
        if (!file.location || options.signal?.aborted) throw err;
      } finally {
        this.files.delete(file);
      }
      if (response?.headers.get('cf-mitigated') === 'challenge') {
        await response.body?.cancel().catch(() => {});
        this.verification.state = 'required';
        this.verification.check();
      }
      if (response) {
        if (!REDIRECTS.has(response.status) || !response.headers.has('location')) return response;
        file.location = response.headers.get('location');
        await response.body?.cancel().catch(() => {});
      }
      url = new URL(file.location, url);
      if (url.protocol !== 'https:' || url.username || url.password) throw Error('官网返回了不安全的文件地址');
      if (url.origin !== ORIGIN) return nativeFetch(url.href, options);
    }
    throw Error('官网文件重定向次数过多');
  }

  async open() {
    if (this.view && !this.view.webContents.isDestroyed()) return;
    this.view = new this.WebContentsView({ webPreferences: {
      session: this.partition(), nodeIntegration: false, contextIsolation: true, sandbox: true,
      backgroundThrottling: false,
    } });
    const wc = this.view.webContents;
    wc.setAudioMuted(true);
    wc.setWindowOpenHandler(() => ({ action: 'deny' }));
    wc.on('will-navigate', event => event.preventDefault());
    wc.on('will-attach-webview', event => event.preventDefault());
    await this.timeout(wc.loadURL(ORIGIN + '/'), 25000);
  }

  async timeout(task, ms) {
    let timer;
    try {
      return await Promise.race([task, new Promise((_resolve, reject) => {
        timer = setTimeout(() => reject(Error('网页版解析超时，请稍后重试')), ms);
      })]);
    } finally { clearTimeout(timer); }
  }

  request(params) {
    const run = async () => {
      if (this.closed) throw Error('网页版解析已关闭');
      clearTimeout(this.timer);
      try {
        this.verification.check();
        await this.open();
        this.verification.check();
        this.pending = { params, sent: false };
        // 仅传递数据；由官网当前脚本生成参数，避免复制易变的网页实现或写死临时音频链接。
        const result = await this.timeout(this.view.webContents.executeJavaScript(`(async () => {
          const params = ${JSON.stringify(params)};
          const value = params.types.startsWith('search') ? params.name : params.id;
          const encoded = encodeURIComponent(String(value)).replace(/[!'()*]/g,
            char => '%' + char.charCodeAt(0).toString(16).toUpperCase());
          if (typeof crc32 !== 'function') return { unavailable: true };
          const s = crc32(encoded);
          const response = await fetch('/api.php?' + new URLSearchParams({ ...params, s }),
            { signal: AbortSignal.timeout(20000) });
          return { status: response.status, body: await response.text(),
            retryAfter: response.headers.get('retry-after') };
        })()`), 25000);
        this.verification.check();
        if (result.unavailable) throw Object.assign(Error('GD 网页暂不可用'), { code: 'GD_UNAVAILABLE' });
        if (result.status >= 200 && result.status < 300) this.verification.state = 'ready';
        return new Response(result.body, { status: result.status,
          headers: result.retryAfter ? { 'Retry-After': result.retryAfter } : {} });
      } catch (err) {
        this.release();
        this.verification.check();
        throw err;
      } finally {
        this.pending = null;
        this.timer = setTimeout(() => this.release(), 30000);
        this.timer.unref?.();
      }
    };
    const task = this.tail.then(run, run);
    this.tail = task.catch(() => {});
    return task;
  }

  release() {
    clearTimeout(this.timer);
    if (this.view && !this.view.webContents.isDestroyed()) this.view.webContents.close();
    this.view = null;
  }

  destroy() { this.closed = true; this.pending = null; this.verification.destroy(); this.release(); }
}

module.exports = { WebsiteApi };
