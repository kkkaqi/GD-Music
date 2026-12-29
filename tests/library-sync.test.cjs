const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const sample = require('../android/app/src/test/resources/library-v1.json');
const { portable, merge, duplicates, SyncFile } = require('../src/main/library-sync');
const song = sample.favorites[0];
const alt = { ...song, source: 'kugou', id: 'alt', artist: ['乙', '甲'] };
const local = { ...song, source: 'local', id: 'local_id', path: 'private' };

test('两端使用相同的同步格式，重复合并无新增，保留本地文件与 Live 版本', () => {
  const state = { favorites: [alt, local], playlists: [{ id: 'demo', name: '本机命名', tracks: [local] }] };
  const changed = merge(state, sample);
  assert.equal(changed.favorites.length, 3);
  assert.equal(changed.favorites[2].access, 'VIP');
  assert.equal(changed.playlists.length, 1);
  assert.equal(changed.playlists[0].name, '本机命名');
  assert.equal(changed.playlists[0].tracks.length, 2);
  assert.equal(merge(changed, sample).added, 0);
  assert.equal(state.favorites.length, 2);
  assert.equal(state.playlists[0].tracks.length, 1);
});

test('老曲目仅按同源同编号补全专辑，不覆盖本地信息也不把同名版本的专辑混用', () => {
  const plain = { ...song, album: '', access: 'VIP' };
  const old = { ...sample, favorites: [plain], playlists: [{ ...sample.playlists[0], tracks: [plain] }] };
  const synced = merge(old, sample);
  assert.equal(synced.favorites[0].album, '专辑甲');
  assert.equal(synced.playlists[0].tracks[0].album, '专辑甲');
  assert.equal(synced.favorites[0].access, 'VIP');
  assert.equal(plain.album, '');
  assert.equal(synced.newFavorites, 1);
  assert.equal(merge({ ...old, favorites: [{ ...plain, album: '保留' }] }, sample).favorites[0].album, '保留');
  assert.equal(merge({ ...old, favorites: [{ ...alt, album: '' }] }, sample).favorites[0].album, '');
});

test('同步只传曲目信息并校验版本和来源', () => {
  const data = portable({ ...sample, favorites: [local, { ...song, token: 'secret', pic: 'private', url: 'secret' }] });
  assert.equal(data.favorites.length, 1);
  assert.doesNotMatch(JSON.stringify(data), /secret|private|local_id/);
  for (const bad of [{ version: 2 }, { playlists: [{}] }, { favorites: [local] }, { favorites: [{ ...song, artist: {} }] }])
    assert.throws(() => merge(sample, { ...sample, ...bad }));
  assert.equal(duplicates([song, alt, sample.favorites[1]]).length, 1);
  assert.equal(duplicates([song, alt])[0].length, 2);
});

test('回写前发现同步文件被其它设备修改则停止', async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-sync-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'library.json');
  fs.writeFileSync(file, JSON.stringify(sample));
  const sync = new SyncFile();
  const preview = await sync.preview(file, { favorites: [], playlists: [] });
  assert.equal(preview.added, 3);
  fs.writeFileSync(file, 'changed');
  await assert.rejects(sync.commit(preview.id, { favorites: [], playlists: [] }), /变更|修改/);
  assert.equal(fs.readFileSync(file, 'utf8'), 'changed');
});

test('旧曲目的数字编号可同步，合并前会再次核对当前曲库', async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-sync-current-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'library.json');
  const sync = new SyncFile();
  let local = { favorites: [], playlists: [] };
  const legacy = { ...song, id: 42, pic_id: 1, lyric_id: 3, url_id: 7 };
  const data = portable({ ...sample, favorites: [legacy] });
  assert.equal(data.favorites[0].id, '42');
  assert.equal(data.favorites[0].pic_id, '1');
  fs.writeFileSync(file, JSON.stringify(data));
  const preview = await sync.preview(file, local);
  const syncing = sync.commit(preview.id, () => local);
  local = { ...local, favorites: [song] };
  await assert.rejects(syncing, /修改/);
  assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')), data);
});
