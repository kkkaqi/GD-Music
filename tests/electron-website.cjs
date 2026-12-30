// 使用隔离的 Electron 配置和本地模拟站点，验证主窗口、官网会话与下载队列的连接。
const { app, BrowserWindow, dialog, globalShortcut, net, session } = require('electron');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const assert = require('node:assert/strict');
const { setTimeout: delay } = require('node:timers/promises');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-website-smoke-'));
app.setPath('userData', dir);
app.setPath('sessionData', dir);
BrowserWindow.prototype.show = function () {};
globalShortcut.register = () => false;
const song = { name: '测试条目', source: 'netease', id: 'fixture', artist: ['本地测试'] };
fs.writeFileSync(path.join(dir, 'state.json'), JSON.stringify({ favorites: [song], autoUpdate: false }));
dialog.showSaveDialog = async () => ({ canceled: false, filePath: path.join(dir, 'saved.mp3') });
const api = require('../src/main/api');
api.search = async () => [];
api.pic = async () => ({ url: '' });
api.lyric = async () => ({ lyric: '' });
global.fetch = async () => { throw Error('Unexpected external request'); };
const originalFetch = net.fetch.bind(net);
const payload = 'local-test-fixture';
let saved = 0, requests = 0, blocked = true, fileBlocked = false;
net.fetch = async (url, options) => {
  if (String(url).startsWith('file:')) return originalFetch(url, options);
  assert.equal(url, 'https://example.test/local.mp3');
  saved++;
  return new Response(payload, { headers: { 'Content-Type': 'audio/mpeg' } });
};

const site = 'https://music.gdstudio.org';
const partition = 'persist:gd-website-api';
app.whenReady().then(() => {
  const isolated = session.fromPartition(partition);
  isolated.protocol.handle('https', request => {
    const url = new URL(request.url);
    if (url.origin !== site) return new Response('', { status: 403 });
    if (blocked || fileBlocked && url.pathname !== '/api.php') return new Response('<p>Local verification fixture</p>', {
      status: 403, headers: { 'Content-Type': 'text/html', 'cf-mitigated': 'challenge' },
    });
    if (url.pathname === '/api.php') {
      requests++;
      return Response.json({ url: site + '/cache/redirect', br: 320 });
    }
    if (url.pathname === '/cache/redirect') {
      return Response.redirect(requests === 1 ? site + '/cache/fixture.mp3' : 'https://example.test/local.mp3', 302);
    }
    if (url.pathname === '/cache/fixture.mp3') {
      saved++;
      return new Response(payload, { headers: { 'Content-Type': 'audio/mpeg' } });
    }
    return new Response('<script>function crc32(){return "fixture"}</script>', {
      headers: { 'Content-Type': 'text/html' },
    });
  });
});

require('../src/main/main');
async function waitFor(fn, label) {
  for (let i = 0; i < 220; i++) {
    const result = await fn();
    if (result) return result;
    await delay(60);
  }
  throw Error('等待超时 ' + label);
}
const watchdog = setTimeout(() => { console.error('Verification smoke timeout'); app.exit(1); }, 60000);
app.whenReady().then(async () => {
  const main = BrowserWindow.getAllWindows()[0];
  const wc = main.webContents;
  wc.setBackgroundThrottling(false);
  const js = expression => wc.executeJavaScript(expression, true);
  if (wc.isLoading()) await new Promise(resolve => wc.once('did-finish-load', resolve));
  const status = () => js('window.bridge.audio.status().then(r=>r.data)');
  const portal = () => BrowserWindow.getAllWindows().find(w => w.webContents.session === session.fromPartition(partition));
  const click = async (selector, text) => {
    const expr = 'Array.from(document.querySelectorAll(' + JSON.stringify(selector) +
      ')).find(b => b.textContent.includes(' + JSON.stringify(text) + ') && !b.disabled)';
    await waitFor(() => js('!!' + expr), text);
    await js(expr + '.click()');
  };
  assert.equal(await js('typeof window.bridge.audio.verify'), 'function');
  await click('.menu-item', '我喜欢的音乐');
  await waitFor(async () => (await status()).waitingVerification === 1, '等待用户验证');
  assert.equal((await status()).failed, 0);
  assert.equal(portal(), undefined);
  assert.equal(requests, 0);
  await click('.coll-meta button', '去验证');
  const cancelled = await waitFor(portal, '验证窗口');
  assert.equal(await cancelled.webContents.executeJavaScript('typeof window.bridge'), 'undefined');
  cancelled.close();
  await waitFor(() => !portal(), '关闭后保留队列');
  assert.equal((await status()).waitingVerification, 1);
  await click('.menu-item', '设置');
  const toggle = "Array.from(document.querySelectorAll('.settings label.pref')).find(l => l.textContent.includes('自动下载最高音质'))?.querySelector('input')";
  await waitFor(() => js('!!' + toggle), '自动下载最高音质设置');
  assert.equal(await js(toggle + '.checked'), true);
  for (const enabled of [false, true]) {
    await click('.settings label.pref', '自动下载最高音质');
    await waitFor(() => js('window.bridge.state.load().then(r => r.data.autoDownloadHighest === ' + enabled + ')'), '保存下载音质偏好');
    assert.equal(await js(toggle + '.checked'), enabled);
    assert.equal((await status()).waitingVerification, 1);
    assert.equal(requests, 0);
  }
  console.log('PASS changing automatic download quality keeps the existing paused favorite');
  await click('.settings nav button', '音源管理');
  await click('.sources button', '官网验证');
  const interactive = await waitFor(portal, '设置入口');
  assert.notEqual(interactive.webContents.session, session.defaultSession);
  assert.equal(interactive.webContents.session.isPersistent(), true);
  if (interactive.webContents.isLoading()) await new Promise(resolve => interactive.webContents.once('did-finish-load', resolve));
  blocked = false;
  interactive.webContents.reload();
  await waitFor(async () => !portal() && (await status()).ready === 1, '验证通过后恢复');
  assert.equal(saved, 1);
  assert.equal(requests, 1);
  assert.equal((await status()).waitingVerification, 0);
  assert.equal(await js("document.querySelector('.content').scrollWidth > document.querySelector('.content').clientWidth + 1"), false);
  console.log('PASS favorites pause, cancel, settings, isolated session and queue resume');
  blocked = true;
  const manual = js("window.bridge.file.downloadTrack({source:'netease',id:'manual',name:'测试'})");
  const expired = await waitFor(portal, '手动下载时重新验证');
  if (expired.webContents.isLoading()) await new Promise(resolve => expired.webContents.once('did-finish-load', resolve));
  blocked = false;
  expired.webContents.reload();
  const result = await manual;
  assert.equal(result.ok, true);
  assert.equal(result.data.saved, true);
  assert.equal(fs.readFileSync(result.data.filePath, 'utf8'), payload);
  assert.equal(saved, 2);
  assert.equal(requests, 2);
  assert.equal(portal(), undefined);
  console.log('PASS session expiration and resuming manual download exactly once');
  fileBlocked = true;
  const attempt = js("window.bridge.file.downloadTrack({source:'netease',id:'cancel',name:'取消测试'})");
  const filePrompt = await waitFor(portal, '同域文件要求验证');
  filePrompt.close();
  const cancellation = await attempt;
  assert.equal(cancellation.ok, true, cancellation.error);
  assert.equal(cancellation.data.saved, false);
  assert.equal(cancellation.data.verificationCancelled, true);
  assert.equal((await status()).website, 'required');
  assert.equal(saved, 2);
  assert.equal(requests, 3);
  await waitFor(() => !portal(), '取消后关闭验证窗口');
  // 无界面测试不会收到系统的焦点切换，模拟用户回到原先打开的设置页。
  await js("window.dispatchEvent(new Event('focus'))");
  await waitFor(() => js("document.querySelector('.website-check p').textContent.includes('需要重新验证')"),
    '重新显示验证提醒');
  console.log('PASS file challenge cancellation, no extra request and no file written');
  clearTimeout(watchdog);
  app.quit();
}).catch(err => { console.error(err); app.exit(1); });
