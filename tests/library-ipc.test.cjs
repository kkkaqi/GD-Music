const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { registerLibrary } = require('../src/main/library-ipc');
const { AudioCache } = require('../src/main/audio-cache');
const { LocalLibrary } = require('../src/main/local-library');
const store = require('../src/main/store');
const sample = require('../android/app/src/test/resources/library-v1.json');

function library(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-ipc-'));
  t.after(() => { store.close(); fs.rmSync(dir, { recursive: true, force: true }); });
  const file = path.join(dir, 'sync.json');
  const select = { filePath: file, filePaths: [dir], canceled: false };
  const dialog = { showOpenDialog: async () => select, showSaveDialog: async () => select };
  const handlers = {};
  const audioCache = new AudioCache(path.join(dir, 'audio'), async () => { throw Error('offline'); });
  const synced = [];
  audioCache.syncFavorites = (...args) => synced.push(args);
  store.init(dir);
  const current = registerLibrary({ handle: (name, fn) => { handlers[name] = fn; },
    dialog, store, getWindow: () => null, audioCache, localMusic: new LocalLibrary(dir) });
  return { dir, file, audioCache, current, select, synced, call: (name, data = {}) => handlers[name](data) };
}

test('旧收藏沿用原音质，新同步的收藏使用本机开关，导出不包含下载偏好', async t => {
  const { call, dir, file, select } = library(t);
  const legacy = { source: 'netease', id: 'legacy', name: 'old', artist: [] };
  fs.writeFileSync(path.join(dir, 'state.json'), JSON.stringify({ quality: '192', favorites: [legacy] }));
  const state = call('state:load');
  assert.equal(state.favorites[0].downloadQuality, '192');
  call('state:save', { state: { ...state, quality: '320' } });
  fs.writeFileSync(file, JSON.stringify(sample));
  select.filePaths = [file];
  const preview = await call('library:preview');
  const result = await call('library:sync', { id: preview.id, writeBack: true });
  assert.deepEqual(result.favorites.map(t => t.downloadQuality), ['192', 'highest', 'highest']);
  assert.doesNotMatch(fs.readFileSync(file, 'utf8'), /downloadQuality|autoDownloadHighest/);
});

test('异常下载档位在加载时固定为原音质，保持已关闭的最高音质选项', t => {
  const { call, dir } = library(t);
  fs.writeFileSync(path.join(dir, 'state.json'), JSON.stringify({
    autoDownloadHighest: false, quality: '740',
    favorites: [{ source: 'netease', id: 'old', name: 'old', downloadQuality: 'invalid' }],
  }));
  const loaded = call('state:load');
  assert.equal(loaded.autoDownloadHighest, false);
  assert.equal(loaded.favorites[0].downloadQuality, '740');
});

test('设置目录后备份还原，只恢复注册过的编号，不移动原文件', async t => {
  const { call, dir, audioCache } = library(t);
  const file = path.join(dir, 'demo.wav');
  fs.writeFileSync(file, 'demo');
  await call('state:load');
  await call('audio:directory', { reset: false });
  const state = { ...store.DEFAULTS, musicFolder: '../ignored', quality: '740' };
  await call('state:save', { state });
  const snapshot = await call('state:backup');
  await call('audio:directory', { reset: true });
  assert.notEqual(audioCache.musicDir, dir);
  const restored = await call('state:restore', { id: snapshot.id });
  assert.equal(restored.quality, '740');
  assert.equal(audioCache.musicDir, dir);
  assert.equal(fs.readFileSync(file, 'utf8'), 'demo');
});

test('恢复已写入主文件后若新快照失败，界面保持与磁盘一致并显示警告', async t => {
  const { Snapshots } = require('../src/main/snapshots');
  const { call, dir, current } = library(t);
  await call('state:load');
  await call('state:save', { state: { ...store.DEFAULTS, quality: '740' } });
  const selected = await call('state:backup');
  await call('state:save', { state: { ...store.DEFAULTS, quality: '128' } });
  const save = Snapshots.prototype.save;
  t.mock.method(Snapshots.prototype, 'save', function (data) {
    if (data.quality === '740') throw Object.assign(Error('disk full'), { code: 'ENOSPC' });
    return save.call(this, data);
  });
  const restored = await call('state:restore', { id: selected.id });
  assert.equal(restored.quality, '740');
  assert.equal(current().quality, '740');
  assert.equal(JSON.parse(fs.readFileSync(path.join(dir, 'state.json'))).quality, '740');
  assert.match(restored.recoveryNotice, /备份.*失败/);
  assert.ok(call('state:backups').some(row => row.id === selected.id));
});

test('本地音乐单独检测重复，跨端合并后重新导出不泄漏本机数据', async t => {
  const { call, dir, current, file, select, synced } = library(t);
  for (const ext of ['wav', 'mp3']) fs.writeFileSync(path.join(dir, '歌名 - 歌手.' + ext), 'demo');
  const { tracks } = await call('local:scan');
  await call('state:load');
  await call('state:save', { state: { ...store.DEFAULTS, favorites: [tracks[0]] } });
  const groups = await call('library:duplicates');
  assert.equal(groups[0].name, '本地音乐');
  assert.equal(groups[0].tracks.length, 2);
  fs.writeFileSync(file, JSON.stringify(sample));
  select.filePaths = [file];
  const preview = await call('library:preview');
  await call('library:sync', { id: preview.id, writeBack: true });
  assert.equal(current().favorites.length, 3);
  assert.equal(synced.at(-1)[0].length, 3);
  assert.equal(JSON.parse(fs.readFileSync(file)).favorites.length, 2);
  await call('library:export');
  const raw = fs.readFileSync(file, 'utf8');
  assert.doesNotMatch(raw, /musicFolder|local|volume|gd-ipc-/);
  assert.equal(JSON.parse(raw).playlists.length, 1);
});
