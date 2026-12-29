const { test } = require('node:test');
const assert = require('node:assert/strict');
const { setup, ok, deferred, track } = require('./helpers/renderer.cjs');
const tick = () => new Promise(setImmediate);

test('冷启动先获取音频，成功后按歌词、封面顺序请求', async () => {
  const address = deferred(), calls = [];
  const { a } = setup({
    url: () => { calls.push('url'); return address.promise; },
    lyric: async () => { calls.push('lyric'); return ok({ lyric: '' }); },
    pic: async () => { calls.push('pic'); return ok({ url: 'https://example.test/a' }); },
  });
  a.setQueue([{ ...track, pic_id: 'p', lyric_id: 'l' }], 0, false);
  const start = a.loadAndPlay();
  assert.deepEqual(calls, ['url']);
  address.resolve(ok({ url: 'https://example.test/x.mp3' }));
  await start;
  assert.deepEqual(calls, ['url', 'lyric', 'pic']);
});

for (const [mode, length] of [['single', 1], ['order', 3], ['shuffle', 3]]) {
  test(mode + ' 整队失败后停止，手动重试开启新一轮', async () => {
    const urls = [], searches = [];
    const { a, fire } = setup({
      url: async p => { urls.push(p.id); throw Error('offline'); },
      search: async p => { searches.push(p.source); return ok([]); },
    });
    a.S.mode = mode;
    a.setQueue(Array.from({ length }, (_, i) => ({ ...track, id: String(i) })), 0, false);
    await a.loadAndPlay();
    for (let i = 0; i < 6; i++) { fire(1500); await tick(); }
    assert.equal(urls.length, length);
    assert.equal(new Set(urls).size, length);
    assert.ok(searches.length <= length * (a.SOURCES.length - 1));
    assert.equal(a.player.playing, false);
    a.togglePlay(); await tick();
    assert.equal(urls.length, length + 1);
  });
}

test('自动换源显示真实平台，队列和收藏操作保留原曲身份', async () => {
  const { a } = setup({
    url: async p => p.source === track.source ? { ok: false } : ok({ url: 'https://example.test/x.mp3' }),
    search: async p => ok([{ ...track, source: p.source, id: 'alt' }]),
  });
  a.S.favorites = [track];
  a.setQueue([track], 0, false);
  await a.loadAndPlay();
  assert.notEqual(a.currentTrack.value.source, track.source);
  assert.equal(a.isCurrent(track), true);
  assert.equal(a.isLiked(a.currentTrack.value), true);
  assert.equal(a.serialize().queue[0].source, track.source);
  a.toggleLikeCurrent();
  assert.equal(a.S.favorites.length, 0);
  a.toggleLikeCurrent();
  assert.equal(a.S.favorites.length, 1);
  assert.equal(a.isLiked(track), true);
});
