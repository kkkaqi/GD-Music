const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { LocalLibrary } = require('../src/main/local-library');
const { AudioCache } = require('../src/main/audio-cache');
const { setup, ok } = require('./helpers/renderer.cjs');
function folder(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-library-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

test('递归导入、跳过空文件，重复扫描去重，不暴露路径并支持离线拖动', async t => {
  const dir = folder(t);
  const sub = path.join(dir, 'sub');
  fs.mkdirSync(sub);
  fs.writeFileSync(path.join(dir, 'note.txt'), 'abc');
  fs.writeFileSync(path.join(dir, 'empty.wav'), '');
  const file = path.join(sub, '曲名 - 歌手.wav');
  fs.writeFileSync(file, 'RIFF0000WAVEfmt ');
  const library = new LocalLibrary(dir);
  const first = await library.scan(dir);
  assert.equal(first.added, 1);
  const [track] = first.tracks;
  assert.equal(track.name, '曲名');
  assert.deepEqual(track.artist, ['歌手']);
  assert.equal((await library.scan(dir)).added, 0);
  const reopened = new LocalLibrary(dir);
  const meta = await reopened.resolve(track.id);
  assert.doesNotMatch(JSON.stringify([track, meta]), /gd-library-/);
  const part = await reopened.serve(new Request(meta.url, { headers: { Range: 'bytes=0-3' } }));
  assert.equal(part.status, 206);
  assert.equal(await part.text(), 'RIFF');
  await assert.rejects(reopened.resolve('../note.txt'));
  fs.unlinkSync(file);
  await assert.rejects(reopened.resolve(track.id));
});

test('本地导入只在本机播放，失败不上传歌名找替补，不安排下载或删除', async t => {
  let searches = 0, lyrics = 0;
  const track = { id: 'id', name: '本地', source: 'local', artist: ['甲'] };
  const { a } = setup({
    url: async () => { throw Error('文件不在'); },
    search: async () => { searches++; return ok([]); },
    lyric: async () => { lyrics++; return ok({ lyric: '' }); },
  });
  a.setQueue([track], 0, false);
  await a.loadAndPlay();
  assert.equal(searches, 0);
  assert.equal(lyrics, 0);
  const cache = new AudioCache(folder(t), async () => { throw Error('本地文件不应下载'); });
  cache.syncFavorites([track]);
  await cache.idle();
  assert.equal(cache.status().total, 0);
  assert.equal(cache.status().streamOnly, 0);
});

test('切换音乐目录后新旧离线文件均能播放，同名的外部文件不受取消收藏影响', async t => {
  const dir = folder(t), next = folder(t);
  const make = () => new AudioCache(dir, async () => ({ url: 'https://example.test/x.mp3', br: 128 }),
    async () => new Response('example', { headers: { 'Content-Type': 'audio/mpeg' } }));
  const cache = make();
  const a = { id: 'a', name: 'A', artist: ['B'], source: 'netease' };
  const b = { ...a, id: 'b', name: 'B' };
  const old = (await cache.ensure(a)).file;
  cache.chooseDirectory(next);
  const saved = (await cache.ensure(b)).file;
  assert.equal(path.dirname(saved), next);
  const reopened = make();
  assert.equal(reopened.lookup(a).file, old);
  assert.equal(reopened.lookup(b).file, saved);
  const unrelated = path.join(next, path.basename(old));
  fs.writeFileSync(unrelated, 'example');
  reopened.syncFavorites([], '320', a);
  assert.equal(fs.existsSync(old), false);
  assert.equal(fs.existsSync(unrelated), true);
  reopened.chooseDirectory(null);
  assert.equal(reopened.lookup(b).file, saved);
});

test('外置音乐盘断开时不覆盖原索引、不发网络请求，重连后正常识别', async t => {
  const dir = folder(t), disk = path.join(dir, 'external');
  fs.mkdirSync(disk);
  const track = { id: 'offline', name: 'Offline', source: 'netease' };
  let calls = 0;
  const cache = new AudioCache(dir, async () => {
    calls++;
    return { url: 'https://example.test/test.mp3', br: 128 };
  }, async () => new Response('example', { headers: { 'Content-Type': 'audio/mpeg' } }));
  cache.chooseDirectory(disk);
  const file = (await cache.ensure(track)).file;
  const disconnected = path.join(dir, 'disconnected');
  fs.renameSync(disk, disconnected);
  await assert.rejects(cache.ensure({ ...track, id: 'another' }), /目录|磁盘/);
  cache.chooseDirectory(null);
  cache.syncFavorites([track]);
  await cache.idle();
  assert.equal(calls, 1);
  assert.equal(cache.status().failed, 1);
  assert.match(cache.status().directoryError, /目录|磁盘/);
  fs.renameSync(disconnected, disk);
  cache.retry();
  await cache.idle();
  assert.equal(cache.lookup(track).file, file);
  assert.equal(cache.status().ready, 1);
  assert.equal(cache.status().directoryError, '');
});

test('存储配置指向不存在的目录编号时暂停写入', async t => {
  const dir = folder(t);
  fs.writeFileSync(path.join(dir, 'directories.json'), JSON.stringify({ selected: 'missing', paths: {} }));
  const cache = new AudioCache(dir, async () => { throw Error('unexpected call'); });
  await assert.rejects(cache.ensure({ id: 'a', source: 'netease' }), /目录/);
  assert.match(cache.status().directoryError, /目录/);
});
