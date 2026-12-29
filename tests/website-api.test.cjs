const { test } = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const { EventEmitter } = require('node:events');

function setup({ challenge = false, apiChallenge = false } = {}) {
  const views = [], requests = [], signed = [], windows = [], partitions = [];
  let filter, receive, redirect;
  const isolated = {
    webRequest: {
      onBeforeRequest(fn) { filter = fn; }, onResponseStarted(fn) { receive = fn; },
      onBeforeRedirect(fn) { redirect = fn; },
    },
    setPermissionRequestHandler() {}, setPermissionCheckHandler() {}, on() {},
    cookies: { async flushStore() {} },
  };
  const session = { fromPartition(name) { partitions.push(name); return isolated; } };
  const allow = (url, resourceType = 'xhr', webContentsId = views.at(-1)?.webContents.id, method = 'GET', id = 1) => {
    let result; filter({ url, resourceType, webContentsId, method, id }, value => { result = !value.cancel; }); return result;
  };
  const homepage = 'https://music.gdstudio.org/';
  function reply(webContentsId, statusCode, isChallenge, url = homepage) {
    receive?.({ webContentsId, url, statusCode, resourceType: url === homepage ? 'mainFrame' : 'xhr',
      responseHeaders: isChallenge ? { 'CF-Mitigated': ['challenge'] } : {} });
  }
  class BrowserWindow extends EventEmitter {
    constructor(options) {
      super();
      this.options = options;
      windows.push(this);
      this.webContents = Object.assign(new EventEmitter(), {
        id: 1000 + windows.length, setAudioMuted() {}, setWindowOpenHandler(fn) { this.popup = fn; },
        getURL: () => this.url, isDestroyed: () => !!this.closed, executeJavaScript: async () => this.ready,
      });
    }
    async loadURL(url) { this.url = url; }
    navigate(status, blocked, ready) {
      this.ready = ready;
      reply(this.webContents.id, status, blocked);
      this.webContents.emit('did-navigate', {}, this.url, status);
      this.webContents.emit('did-finish-load');
      if (ready) challenge = false;
    }
    destroy() { this.closed = true; this.emit('closed'); }
    isDestroyed() { return !!this.closed; }
    isMinimized() { return false; }
    setMenu() {}
    show() {}
    focus() { this.focused = true; }
  }
  class WebContentsView {
    constructor(options) {
      this.options = options; views.push(this);
      this.webContents = { id: views.length, setAudioMuted() {}, setWindowOpenHandler() {}, on() {},
        isDestroyed: () => this.closed, close: () => { this.closed = true; },
        loadURL: async url => {
          assert.equal(url, homepage);
          reply(this.webContents.id, challenge ? 403 : 200, challenge);
        },
        executeJavaScript: async code => vm.runInNewContext(code, {
          URLSearchParams, AbortSignal, encodeURIComponent, crc32: value => { signed.push(value); return 'website-signature'; },
          fetch: async url => {
            const target = new URL(url, 'https://music.gdstudio.org/');
            assert.ok(allow(target.href)); requests.push(target);
            // 即使网站自动发起同一请求，也不能绕过主进程计数再请求一次。
            assert.equal(allow(target.href), false);
            if (apiChallenge) {
              reply(this.webContents.id, 403, true, target.href);
              return new Response('verification', { status: 403, headers: { 'cf-mitigated': 'challenge' } });
            }
            return { status: 200, headers: new Headers(), text: async () => JSON.stringify({ url: 'https://example.test/song.mp3', br: 320 }) };
          },
        }),
      };
    }
  }
  const { WebsiteApi } = require('../src/main/website-api');
  return { adapter: new WebsiteApi({ WebContentsView, BrowserWindow, session }), views, requests, signed, allow,
    windows, partitions, reply, redirect: d => redirect(d) };
}

const sample = { types: 'url', source: 'netease', id: 'fixture', br: '320' };
const requiresVerification = { code: 'GD_VERIFICATION_REQUIRED' };

test('官网验证拦截后不重复打开页面，用户通过后复用独立持久会话，过期再提示', async t => {
  const { adapter, views, requests, windows, partitions, reply } = setup({ challenge: true });
  t.after(() => adapter.destroy());
  await assert.rejects(adapter.request(sample), requiresVerification);
  await assert.rejects(adapter.request(sample), requiresVerification);
  assert.equal(views.length, 1);
  assert.equal(requests.length, 0);
  assert.equal(windows.length, 0);
  assert.equal(adapter.verificationState, 'required');
  const first = adapter.verify(), second = adapter.verify();
  assert.equal(adapter.verificationState, 'verifying');
  assert.equal(windows.length, 1);
  const win = windows[0];
  assert.equal(win.url, 'https://music.gdstudio.org/');
  assert.equal(win.options.webPreferences.session, views[0].options.webPreferences.session);
  assert.match(partitions[0], /^persist:gd-/);
  win.navigate(403, true, false);
  await assert.rejects(adapter.request(sample), requiresVerification);
  assert.equal(win.isDestroyed(), false);
  win.navigate(200, false, true);
  assert.deepEqual(await Promise.all([first, second]), [true, true]);
  assert.equal(win.isDestroyed(), true);
  assert.equal(adapter.verificationState, 'ready');
  await adapter.request(sample);
  await adapter.request({ ...sample, id: 'second' });
  assert.equal(requests.length, 2);
  assert.equal(windows.length, 1);
  reply(views.at(-1).webContents.id, 403, true, 'https://music.gdstudio.org/api.php');
  await assert.rejects(adapter.request(sample), requiresVerification);
});

test('官网 API 返回验证页时保留验证状态，用户取消或退出不误报成功', async t => {
  const { adapter, windows } = setup({ apiChallenge: true });
  t.after(() => adapter.destroy());
  await assert.rejects(adapter.request(sample), requiresVerification);
  const cancelled = adapter.verify();
  windows[0].destroy();
  assert.equal(await cancelled, false);
  assert.equal(adapter.verificationState, 'required');
  const next = adapter.verify();
  adapter.destroy();
  assert.equal(await next, false);
  assert.equal(windows[1].isDestroyed(), true);
});

test('官网窗口还在加载时关闭，随后的页面加载失败仍视为用户取消', async t => {
  const { adapter, windows } = setup();
  t.after(() => adapter.destroy());
  const pending = adapter.verify();
  const win = windows[0];
  win.emit('close');
  win.webContents.emit('did-fail-load', {}, -2, 'ERR_FAILED', '', true);
  win.destroy();
  assert.equal(await pending, false);
  assert.equal(adapter.verificationState, 'unknown');
});

test('普通拒绝、网络故障和未就绪的页面都不能作为官网验证成功', async t => {
  const { adapter, windows } = setup();
  t.after(() => adapter.destroy());
  const denied = adapter.verify();
  windows[0].navigate(403, false, false);
  assert.ok(windows[0].isDestroyed(), '普通拒绝应提示原因，不等待用户在空白页上验证');
  await assert.rejects(denied, /403/);
  assert.equal(adapter.verificationState, 'unknown');
  const failed = adapter.verify();
  windows[1].webContents.emit('did-fail-load', {}, -105, 'ERR_NAME_NOT_RESOLVED', '', true);
  await assert.rejects(failed, /网络/);
  const notReady = adapter.verify();
  windows[2].navigate(200, false, false);
  await assert.rejects(notReady, /未就绪/);
  assert.equal(adapter.verificationState, 'unknown');
});

test('只有官网同域资源复用验证会话，外部地址不接收官网会话，验证页不能当作文件', async t => {
  const { adapter, allow } = setup();
  t.after(() => adapter.destroy());
  const local = 'https://music.gdstudio.org/cache/fixture';
  const external = 'https://example.test/fixture';
  const native = async (url, opts) => {
    assert.equal(url, external);
    assert.equal(opts.credentials, undefined);
    return new Response('external');
  };
  let sends = 0;
  const session = adapter.partition();
  session.fetch = async (url, opts) => {
    assert.equal(url, local);
    assert.equal(opts.credentials, 'include');
    assert.equal(opts.headers['User-Agent'], undefined);
    assert.equal(allow(url, 'other', null), true);
    assert.equal(allow(url, 'other', null, 'POST'), false);
    assert.equal(allow(url, 'other', 21), false);
    assert.equal(allow(local + '-another', 'other', null), false);
    sends++;
    return sends === 1 ? new Response('local') :
      new Response('challenge', { status: 403, headers: { 'cf-mitigated': 'challenge' } });
  };
  const options = { headers: { Range: 'bytes=0-', 'User-Agent': 'fixture' } };
  assert.equal(await (await adapter.fetchFile(local, options, native)).text(), 'local');
  assert.equal(allow(local, 'other', null), false);
  await assert.rejects(adapter.fetchFile(local, options, native), requiresVerification);
  assert.equal(adapter.verificationState, 'required');
  assert.equal(await (await adapter.fetchFile(external, options, native)).text(), 'external');
  assert.equal(options.headers['User-Agent'], 'fixture');
});

test('Electron 手动跳转仅接受本次文件请求的 HTTPS 地址，跳转到站外时不转交会话', async t => {
  const { adapter, allow, redirect } = setup();
  t.after(() => adapter.destroy());
  const local = 'https://music.gdstudio.org/cache/';
  const external = 'https://example.test/fixture';
  const session = adapter.partition();
  const options = { headers: { Range: 'bytes=0-' } };
  let targets = [local + 'file', external], calls = 0;
  session.fetch = async (url, opts) => {
    assert.equal(opts.redirect, 'manual');
    const id = ++calls;
    assert.ok(allow(url, 'other', null, 'GET', id));
    const redirectURL = targets.shift();
    if (redirectURL) redirect({ id, url, redirectURL, statusCode: 302 });
    redirect({ id: 1234, url, redirectURL: 'https://other.test', statusCode: 302 });
    throw Error('Redirect was cancelled');
  };
  const native = async (url, opts) => {
    assert.equal(url, external);
    assert.equal(opts, options);
    return new Response('fixture');
  };
  assert.equal(await (await adapter.fetchFile(local, options, native)).text(), 'fixture');
  assert.equal(calls, 2);
  await assert.rejects(adapter.fetchFile(local, options, native), /cancelled/);
  targets = ['http://example.test/fixture'];
  await assert.rejects(adapter.fetchFile(local, options, native), /不安全/);
  targets = Array(5).fill(local);
  await assert.rejects(adapter.fetchFile(local, options, native), /重定向次数过多/);
  assert.equal(allow(local, 'other', null), false);
});

test('仅前台验证窗口允许官网验证资源，隔离媒体、弹窗、跨站跳转及后台 API', async t => {
  const { adapter, windows, allow } = setup();
  t.after(() => adapter.destroy());
  const pending = adapter.verify();
  const win = windows[0], wc = win.webContents;
  const prefs = win.options.webPreferences;
  assert.equal(prefs.sandbox, true);
  assert.equal(prefs.nodeIntegration, false);
  assert.equal(prefs.contextIsolation, true);
  assert.equal(prefs.preload, undefined);
  assert.equal(wc.popup().action, 'deny');
  for (const [url, kind] of [
    ['https://music.gdstudio.org/cdn-cgi/challenge-platform/check','xhr'],
    ['https://challenges.cloudflare.com/turnstile/example','subFrame'],
  ]) {
    assert.equal(allow(url, kind, wc.id), true);
    assert.equal(allow(url, kind, 42), false);
  }
  for (const [url, kind] of [
    ['https://music.gdstudio.org/api.php?types=search','xhr'],
    ['https://challenges.cloudflare.com/','mainFrame'],
    ['https://music.gdstudio.org.invalid/','script'],
    ['https://music.gdstudio.org/file.flac','media'],
    ['file:///tmp/example','mainFrame'],
  ]) assert.equal(allow(url, kind, wc.id), false);
  win.destroy();
  assert.equal(await pending, false);
  assert.equal(allow('https://challenges.cloudflare.com/','subFrame',wc.id),false);
});

test('网页版解析使用隔离的无窗口页面，默认拦截网站自动 API 和媒体请求', async t => {
  const { adapter, views, allow } = setup(); t.after(() => adapter.destroy());
  const response = await adapter.request({ types: 'url', source: 'joox', id: 'a+/==', br: '320' });
  assert.equal((await response.json()).br, 320);
  assert.equal(views.length, 1);
  assert.equal(views[0].options.webPreferences.sandbox, true);
  assert.equal(views[0].options.webPreferences.nodeIntegration, false);
  assert.equal(allow('https://music.gdstudio.org/api.php?types=search'), false);
  assert.equal(allow('https://music.gdstudio.org/api.php?types=url&id=other'), false);
  assert.equal(allow('https://evil.test/payload.js', 'script'), false);
  assert.equal(allow('https://music.gdstudio.org/test.mp3', 'media'), false);
  assert.equal(allow('https://music.gdstudio.org/js/player.js', 'script'), true);
});

test('并发解析串行复用网页，歌曲 ID 安全传值，销毁后释放页面', async () => {
  const { adapter, views, requests } = setup();
  const id = "a'+/==; window.injected = true; //";
  await Promise.all([adapter.request({ types: 'url', source: 'joox', id, br: '320' }),
    adapter.request({ types: 'url', source: 'joox', id: 'second', br: '128' })]);
  assert.equal(views.length, 1);
  assert.equal(requests[0].searchParams.get('id'), id);
  assert.equal(requests[0].searchParams.get('s'), 'website-signature');
  assert.equal(requests[1].searchParams.get('br'), '128');
  adapter.destroy();
  assert.equal(views[0].closed, true);
  await assert.rejects(adapter.request({}), /关闭/);
});

test('油管搜索按关键词生成官网签名，后续音源查询按歌曲ID签名', async t => {
  const { adapter, signed, requests } = setup(); t.after(() => adapter.destroy());
  await adapter.request({ types: 'search', source: 'ytmusic', name: "晴天 !()'", count: 20, pages: 2 });
  assert.equal(signed[0], '%E6%99%B4%E5%A4%A9%20%21%28%29%27');
  assert.equal(requests[0].searchParams.get('pages'), '2');
  await adapter.request({ types: 'lyric', source: 'ytmusic', id: 'video-id' });
  assert.equal(signed[1], 'video-id');
});
