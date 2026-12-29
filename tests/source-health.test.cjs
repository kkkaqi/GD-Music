const { test } = require('node:test');
const assert = require('node:assert/strict');
const { setup, ok, track } = require('./helpers/renderer.cjs');
const { RequestGate } = require('../src/main/request-gate');

test('同一时间窗的等待请求按播放、歌词、封面、推荐排序', async () => {
  let time = 0;
  const waits = [], calls = [];
  const gate = new RequestGate({ now: () => time, sleep: () => new Promise(r => waits.push(r)) });
  await gate.acquire();
  const pending = [4, 3, 2, 0].map(priority => gate.acquire({ priority }).then(() => calls.push(priority)));
  for (let i = 0; i < 12 && calls.length < 4; i++) {
    time += 6500;
    for (const resume of waits.splice(0)) resume();
    await new Promise(setImmediate);
  }
  await Promise.all(pending);
  assert.deepEqual(calls, [0, 2, 3, 4]);
});

test('用户顺序只影响自动换源，播放界面显示实际平台和返回的码率', async () => {
  const tried = [];
  const { a } = setup({
    search: async p => { tried.push(p.source); return ok([{ ...track, source: p.source }]); },
    url: async p => p.source === 'netease' ? { ok: false } : ok({ url: 'https://example.test/a.mp3', br: 128 }),
  });
  a.S.sourceOrder = ['migu', 'kugou'];
  a.S.quality = '999';
  a.setQueue([track], 0, false);
  await a.loadAndPlay();
  assert.deepEqual(tried, ['migu']);
  assert.match(a.player.streamLabel, /咪咕.*MP3.*128 kbps/);
  assert.doesNotMatch(a.player.streamLabel, /999|24bit/);
  assert.equal(a.serialize().sourceOrder[0], 'migu');
});

test('官网要求用户验证不算平台故障', () => {
  const { a } = setup();
  const health = new a.SourceHealth();
  health.success('tidal', 'play', 100);
  health.failure('tidal', 'play', { code: 'GD_VERIFICATION_REQUIRED' });
  assert.equal(health.status('tidal', 'play').state, '正常');
});

test('播放连续出错或限流只冷却自动候选，过期后可重新选用', () => {
  const { a } = setup();
  let clock = 1000;
  const health = new a.SourceHealth(() => clock);
  const names = ['netease', 'kugou', 'migu'];
  health.success('kugou', 'play', 300);
  health.success('migu', 'play', 40);
  assert.deepEqual([...health.rank(names)], ['migu', 'kugou', 'netease']);
  health.failure('migu', 'play', {});
  health.failure('migu', 'play', {});
  health.success('migu', 'search', 12);
  assert.equal(health.status('migu', 'search').state, '正常');
  assert.equal(health.status('migu', 'play').state, '暂不可用');
  assert.ok(!health.rank(names).includes('migu'));
  health.failure('kugou', 'play', { status: 429, retryAfterMs: 120000 });
  assert.equal(health.status('kugou', 'play').state, '限流');
  assert.deepEqual([...health.rank(names)], ['netease']);
  clock += 130000;
  assert.equal(health.rank(names).length, 3);
  health.success('migu', 'play', 5);
  assert.equal(health.status('migu', 'play').state, '正常');
});

test('受限曲目、空搜索和本地缓存不作为平台故障', async () => {
  const { a } = setup({ url: async () => ok({ cached: true, url: 'app://bundle/audio-cache/key', ext: 'flac', br: 999 }) });
  await a.Api.search({ source: 'netease', name: 'no results' });
  a.setQueue([track], 0, false);
  await a.loadAndPlay();
  assert.match(a.player.streamLabel, /本地.*FLAC/);
  assert.doesNotMatch(a.player.streamLabel, /999 kbps/);
  assert.equal(a.sourceHealth.status('netease', 'play').state, '未检测');
  assert.notEqual(a.sourceHealth.status('netease', 'search').state, '异常');
});

test('冷却结束重新计数，旧的失败不影响新一轮尝试', () => {
  const { a } = setup();
  let clock = 10;
  const health = new a.SourceHealth(() => clock);
  health.failure('migu', 'play', {});
  health.failure('migu', 'play', {});
  clock += 31000;
  assert.equal(health.status('migu', 'play').state, '未检测');
  health.failure('migu', 'play', {});
  assert.equal(health.status('migu', 'play').state, '异常');
  assert.deepEqual([...health.rank(['migu'])], ['migu']);
});

test('预加载不与当前播放争抢首位，不走收藏保存通道', async () => {
  const { AudioCache } = require('../src/main/audio-cache');
  const priorities = [];
  const cache = new AudioCache(require('node:os').tmpdir(), async (_, options) => priorities.push(options));
  await cache.resolve({ ...track, purpose: 'preload' });
  await cache.resolve(track);
  assert.ok(priorities[0].priority > priorities[1].priority);
  assert.ok(!priorities[0].background && !priorities[1].background);
});
