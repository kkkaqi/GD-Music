const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const state = require('../src/main/store');
const { setup, track } = require('./helpers/renderer.cjs');

function temp(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-state-'));
  t.after(() => { state.close(); fs.rmSync(dir, { recursive: true, force: true }); });
  state.init(dir);
  return path.join(dir, 'state.json');
}

test('收藏默认下载最高音质，关闭后锁定点喜欢时的音质，备份保留选择', t => {
  const file = temp(t);
  fs.writeFileSync(file, JSON.stringify({ quality: '128', favorites: [] }));
  const { a } = setup();
  a.hydrate(state.load());
  assert.equal(a.S.autoDownloadHighest, true);
  a.toggleLike(track);
  assert.equal(a.S.favorites[0].downloadQuality, 'highest');
  a.S.autoDownloadHighest = false;
  a.toggleLike({ ...track, id: '2' });
  a.S.quality = '740';
  assert.equal(a.S.favorites[0].downloadQuality, '128');
  assert.equal(a.S.favorites[1].downloadQuality, 'highest');
  state.save(JSON.parse(JSON.stringify(a.serialize())));
  const backup = state.backup();
  a.S.autoDownloadHighest = true;
  a.hydrate(state.restore(backup.id));
  assert.equal(a.S.autoDownloadHighest, false);
  assert.equal(a.S.favorites[0].downloadQuality, '128');
  a.toggleLike(track);
  a.toggleLike({ ...track, downloadQuality: 'highest' });
  assert.equal(a.S.favorites[0].downloadQuality, '740');
});

for (const source of ['{"favorites":', '[]', '{"favorites":{},"queue":[]}', '{"playlists":[{}]}']) {
  test('无可用备份时禁止覆盖损坏的状态 ' + source, t => {
    const file = temp(t);
    fs.writeFileSync(file, source);
    assert.throws(() => state.load(), /读取|数据/);
    assert.throws(() => state.save(state.DEFAULTS), /保存|只读|读取/);
    state.close();
    assert.equal(fs.readFileSync(file, 'utf8'), source);
  });
}

test('新用户和仅有旧歌单字段的配置可保存', t => {
  const file = temp(t);
  assert.deepEqual(state.load().favorites, []);
  state.save({ ...state.DEFAULTS, favorites: [track] });
  state.close();
  assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')).favorites, [track]);
  fs.writeFileSync(file, JSON.stringify({ playlists: [{ id: 'a', name: 'a', tracks: [track] }] }));
  assert.equal(state.load().playlists[0].tracks.length, 1);
});

test('渲染进程读取失败时，即使改变设置也不发出空库保存', async () => {
  const { a, bridge, fire } = setup();
  let writes = 0;
  bridge.state.load = async () => { throw Error('offline'); };
  bridge.state.save = async () => { writes++; };
  await a.loadState();
  a.setVolume(0.5); fire(400);
  assert.equal(writes, 0);
  assert.ok(a.ui.libraryError);
});

test('自动备份可恢复最近的设置、歌单与收藏，并原样保留损坏的文件', t => {
  const file = temp(t);
  const data = { ...state.load(), source: 'migu', favorites: [track],
    playlists: [{ id: 'x', name: '试验', tracks: [track] }] };
  state.save(data); state.close();
  assert.ok(state.listBackups().length);
  fs.writeFileSync(file, 'truncated');
  state.init(path.dirname(file));
  const recovered = state.load();
  assert.equal(recovered.source, 'migu');
  assert.equal(recovered.playlists[0].name, '试验');
  assert.equal(recovered.favorites[0].id, track.id);
  assert.ok(state.notice());
  state.save(recovered); state.close();
  const damaged = fs.readdirSync(path.dirname(file)).find(n => n.startsWith('state.damaged-'));
  assert.equal(fs.readFileSync(path.join(path.dirname(file), damaged), 'utf8'), 'truncated');
});

test('手动恢复前留存原库，禁用路径穿越，损坏备份不参与还原', t => {
  const file = temp(t);
  const saved = { ...state.load(), favorites: [track] };
  state.save(saved);
  const first = state.backup();
  state.save({ ...saved, favorites: [], quality: '999' });
  assert.throws(() => state.restore('../state.json'));
  const restored = state.restore(first.id);
  assert.equal(restored.favorites.length, 1);
  const undo = state.listBackups().find(b => b.favorites === 0);
  assert.ok(undo);
  assert.equal(state.restore(undo.id).quality, '999');
  fs.writeFileSync(path.join(path.dirname(file), 'backups', first.id), 'bad');
  assert.throws(() => state.restore(first.id));
  assert.equal(state.load().quality, '999');
});

test('播放进度变化不生成一串快照', t => {
  temp(t);
  const saved = { ...state.load(), favorites: [track] };
  for (let i = 0; i < 30; i++) {
    state.save({ ...saved, lastTime: i });
    state.close();
  }
  assert.equal(state.listBackups().length, 1);
});

test('跨启动仅更新进度也不会挤掉以前的备份，手动备份不重复', t => {
  const file = temp(t);
  state.save({ ...state.load(), favorites: [track] });
  state.backup();
  for (let i = 1; i <= 3; i++) {
    state.init(path.dirname(file));
    state.save({ ...state.load(), lastTime: i });
    state.close();
  }
  assert.equal(state.listBackups().length, 1);
});

test('手动还原后立刻损坏配置，自动恢复的也是用户刚选中的版本', t => {
  const file = temp(t);
  state.save({ ...state.load(), favorites: [track] });
  const first = state.backup();
  state.save({ ...state.DEFAULTS, quality: '740' });
  state.restore(first.id);
  fs.writeFileSync(file, 'truncated');
  state.init(path.dirname(file));
  assert.deepEqual(state.load().favorites, [track]);
  assert.ok(state.listBackups().some(b => b.favorites === 0));
});

test('旧数据缺少歌手字段仍可显示、导出、备份和恢复，数字音质沿用原值', t => {
  const { portable } = require('../src/main/library-sync');
  const file = temp(t);
  const legacy = { id: 'old-1', source: 'netease', name: '旧曲' };
  fs.writeFileSync(file, JSON.stringify({ favorites: [legacy], queue: [legacy], recent: [legacy],
    lastTrack: legacy, playlists: [{ id: 'p', name: '演示', tracks: [{ ...legacy, artist: null }] }], quality: 740 }));
  const saved = state.load();
  for (const song of [saved.favorites[0], saved.queue[0], saved.recent[0], saved.lastTrack, saved.playlists[0].tracks[0]]) {
    assert.deepEqual(song.artist, []);
    assert.equal(song.artist.join(' / '), '');
  }
  assert.equal(saved.quality, '740');
  const exported = portable(saved);
  assert.equal(exported.favorites[0].id, 'old-1');
  assert.equal(exported.playlists[0].tracks[0].name, legacy.name);
  assert.deepEqual(state.restore(state.backup().id).favorites[0].artist, []);
});

test('无效偏好回到安全的默认值，保留收藏和旧版数字 ID', t => {
  const file = temp(t);
  fs.writeFileSync(file, JSON.stringify({ favorites: [{ ...track, id: 12 }], volume: 2,
    queueIndex: 'NaN', lastTrack: 'bad', deleteOnUnlike: 'false', mode: 'invalid', quality: 'broken' }));
  const saved = state.load();
  assert.equal(saved.favorites[0].id, 12);
  assert.equal(saved.volume, state.DEFAULTS.volume);
  assert.equal(saved.queueIndex, 0);
  assert.equal(saved.mode, 'order');
  assert.equal(saved.quality, state.DEFAULTS.quality);
  assert.equal(saved.lastTrack, null);
  assert.equal(saved.deleteOnUnlike, false);
});
