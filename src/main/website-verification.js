'use strict';

const ORIGIN = 'https://music.gdstudio.org';
const PARTITION = 'persist:gd-website-api';
const CHALLENGE_ORIGIN = 'https://challenges.cloudflare.com';

function isHome(url) {
  return url?.origin === ORIGIN && url.pathname === '/' && !url.username && !url.password;
}

function isChallenge(headers = {}) {
  return Object.entries(headers).some(([key, values]) =>
    key.toLowerCase() === 'cf-mitigated' && values.includes('challenge'));
}

// 仅用户主动打开的窗口可以加载验证组件。远程页面没有 preload、应用 IPC 或下载权限。
function allowVerification(url, type) {
  if (type === 'mainFrame') return isHome(url);
  if (!url || ['media', 'object', 'webSocket'].includes(type)) return false;
  if (url.origin === CHALLENGE_ORIGIN) return true;
  return url.origin === ORIGIN && (url.pathname.startsWith('/cdn-cgi/') ||
    url.pathname === '/time' || (type === 'script' && url.pathname.startsWith('/js/')) ||
    ['stylesheet', 'image', 'font'].includes(type) && url.pathname !== '/api.php');
}

class WebsiteVerification {
  constructor(BrowserWindow) {
    this.BrowserWindow = BrowserWindow;
    this.active = null;
    this.state = 'unknown';
  }

  owns(id) {
    return !!this.active && this.active.id === id;
  }

  observe(details) {
    const url = URL.parse(details.url);
    if (url?.origin !== ORIGIN) return;
    const home = details.resourceType === 'mainFrame' && isHome(url);
    if (!home && url.pathname !== '/api.php') return;
    const challenge = isChallenge(details.responseHeaders);
    if (challenge) this.state = 'required';
    if (home && this.owns(details.webContentsId)) {
      this.active.loaded = !challenge && details.statusCode >= 200 && details.statusCode < 300;
      this.active.failure = !challenge && details.statusCode >= 400 ? details.statusCode : 0;
    }
  }

  check() {
    if (this.state === 'required') {
      throw Object.assign(Error('请先在 GD Music 中完成官网验证'), { code: 'GD_VERIFICATION_REQUIRED' });
    }
  }

  open(parent, session) {
    if (this.active) {
      const { win, result } = this.active;
      if (win.isMinimized()) win.restore();
      win.show();
      win.focus();
      return result;
    }
    const win = new this.BrowserWindow({
      parent, title: 'GD 音乐台官网验证 · music.gdstudio.org', width: 720, height: 600,
      show: false, autoHideMenuBar: true, backgroundColor: '#ffffff',
      webPreferences: { session, sandbox: true, contextIsolation: true, nodeIntegration: false,
        webviewTag: false, navigateOnDragDrop: false, devTools: false },
    });
    const wc = win.webContents;
    const { promise: result, resolve, reject } = Promise.withResolvers();
    const current = this.active = { win, id: wc.id, result, loaded: false, failure: 0 };
    const finish = (ok, error, closing = false) => {
      if (this.active !== current) return;
      this.active = null;
      clearTimeout(timer);
      if (ok) this.state = 'ready';
      if (!closing && !win.isDestroyed()) win.destroy();
      if (error) reject(new Error(error));
      else resolve(ok);
    };
    const timer = setTimeout(() => finish(false, '官网验证超时，请稍后再试'), 180000);
    timer.unref();
    const failed = () => finish(false, '无法打开 GD 官网验证页，请检查网络后重试');
    win.setMenu(null);
    win.on('page-title-updated', event => event.preventDefault());
    // 正在加载时关窗，loadURL 可能先于 closed 以 ERR_FAILED 结束。
    win.once('close', () => finish(false, null, true));
    win.once('closed', () => finish(false));
    wc.on('will-prevent-unload', event => event.preventDefault());
    wc.setAudioMuted(true);
    wc.setWindowOpenHandler(() => ({ action: 'deny' }));
    wc.on('will-attach-webview', event => event.preventDefault());
    for (const eventName of ['will-navigate', 'will-redirect']) {
      wc.on(eventName, (event, address) => {
        if (event.isMainFrame !== false && !isHome(URL.parse(event.url || address))) event.preventDefault();
      });
    }
    wc.on('did-start-navigation', (event, _url, inPlace, mainFrame) => {
      if ((event.isMainFrame ?? mainFrame) && !(event.isSameDocument ?? inPlace)) {
        current.loaded = false;
        current.failure = 0;
      }
    });
    wc.on('render-process-gone', failed);
    wc.on('did-fail-load', (_e, code, _desc, _url, mainFrame) => {
      if (mainFrame && code !== -3) failed();
    });
    wc.on('did-finish-load', async () => {
      if (current.failure) return finish(false, 'GD 官网暂时无法访问（HTTP ' + current.failure + '），请稍后重试');
      if (!current.loaded || !isHome(URL.parse(wc.getURL()))) return;
      try {
        // 只在官网正常返回首页后确认页面已可用。验证步骤由用户在网站中完成。
        const ready = await wc.executeJavaScript("typeof crc32 === 'function'");
        if (!current.loaded || this.active !== current) return;
        if (!ready) return finish(false, '官网页面尚未就绪，请稍后重新验证');
        await session.cookies.flushStore();
        if (current.loaded) finish(true);
      } catch {
        if (current.loaded) finish(false, '官网会话未能保存，请重新验证');
      }
    });
    win.show();
    win.loadURL(ORIGIN + '/').catch(err => {
      if (err.code !== 'ERR_ABORTED' && err.errno !== -3) failed();
    });
    return result;
  }

  destroy() {
    this.active?.win.destroy();
  }
}

module.exports = { WebsiteVerification, ORIGIN, PARTITION, allowVerification };
