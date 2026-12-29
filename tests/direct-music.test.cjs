const test = require('node:test');
const assert = require('node:assert/strict');
const api = require('../src/main/api');
const { setup, ok, track } = require('./helpers/renderer.cjs');

test('街声按歌曲去重并获取 HLS 清单，Audius 只接入公开播放', async t => {
  const html = '<li class="work-item item_box"><button class="js-search" data-id="123"></button>' +
    '<h4><a>Song &amp; Music</a></h4><h5><a>Artist</a></h5></li>';
  t.mock.method(global, 'fetch', async (url, options) => {
    if (url.pathname === '/search/') return new Response(html + html);
    if (url.hostname === 'api.audius.co') return Response.json({ data: [
      { id: 'a', title: '公开', is_streamable: true, user: { name: '甲' } },
      { id: 'b', title: '受限', is_streamable: true, is_stream_gated: true },
    ] });
    assert.equal(options.method, 'POST');
    return Response.json({ file: 'https://hls.streetvoice.cn/123.m3u8' });
  });
  const street = await api.search({ source: 'streetvoice', name: '测试' });
  assert.equal(street.length, 1);
  assert.equal(street[0].name, 'Song & Music');
  assert.equal((await api.trackUrl(street[0])).url, 'https://hls.streetvoice.cn/123.m3u8');
  const songs = await api.search({ source: 'audius', name: '测试' });
  assert.deepEqual(songs.map(s => s.name), ['公开', '受限']);
  assert.deepEqual(songs.filter(s => !s.access).map(s => s.name), ['公开']);
  await assert.rejects(api.trackUrl(songs[1]), /播放限制/);
  assert.equal((await api.trackUrl(songs[0])).url, 'https://api.audius.co/v1/tracks/a/stream');
});

test('保留 JOOX 偏好，停用音源只迁移搜索偏好，收藏和队列仍可查找原缓存', async () => {
  for (const source of ['tencent', 'kuwo', 'joox']) {
    const { a, bridge } = setup();
    const old = { ...track, source };
    bridge.state.load = async () => ok({ source, favorites: [old], queue: [old] });
    await a.loadState();
    assert.equal(a.S.source, source === 'joox' ? 'joox' : 'kugou');
    assert.equal(a.S.favorites[0].source, source);
    assert.equal(a.S.queue[0].source, source);
  }
});

test('酷狗独立搜索和刷新，不占用 GD 请求额度', async t => {
  const hash = '1'.repeat(32);
  const calls = [];
  t.mock.method(global, 'fetch', async url => {
    calls.push(url.hostname);
    if (url.hostname === 'songsearch.kugou.com') {
      assert.equal(url.searchParams.get('page'), '2');
      const row = { FileHash: hash, SongName: '歌', SingerName: '甲&乙', Privilege: 0, PayType: 0 };
      return Response.json({ status: 1, data: { lists: [row, { ...row, PayType: 1 }] } });
    }
    return Response.json({ status: 1, hash, privilege: 0, pay_type: 0, bitRate: 128,
      url: 'https://sharefs.kugou.com/' + calls.length + '.mp3' });
  });
  const results = await api.search({ source: 'kugou', name: '歌', pages: 2 });
  assert.equal(results.length, 1);
  assert.deepEqual(results[0].artist, ['甲', '乙']);
  assert.equal((await api.trackUrl(results[0])).br, 128);
  assert.match((await api.trackUrl(results[0], { refresh: true })).url, /3\.mp3$/);
  assert.deepEqual(calls, ['songsearch.kugou.com', 'm.kugou.com', 'm.kugou.com']);
  assert.equal(api.quota().used, 0);
});

test('咪咕展示 VIP，排除重复项、试听地址和非平台地址', async t => {
  const row = { name: '歌', contentId: '123', copyrightId: '014X', chargeAuditions: '0',
    rateFormats: [{ formatType: 'PQ', price: '0' }] };
  t.mock.method(global, 'fetch', async url => {
    if (url.hostname === 'c.musicapp.migu.cn') return Response.json({ code: '000000',
      songResultData: { result: [row, { ...row, chargeAuditions: '1' }, { ...row, rateFormats: [] },
        { ...row, contentId: '456', chargeAuditions: '1', rateFormats: [{ formatType: 'PQ', showTag: ['vip'] }] }] } });
    return Response.json({ code: '000000', data: { auditionsLength: 60, url: 'https://cdn.migu.cn/clip.mp3' } });
  });
  const songs = await api.search({ source: 'migu', name: '歌' });
  assert.deepEqual(songs.filter(s => !s.access).map(s => s.id), ['123-014X']);
  assert.equal(songs.length, 2);
  assert.equal(songs[1].access, 'VIP');
  await assert.rejects(api.trackUrl(songs[1]), /播放限制/);
  await assert.rejects(api.trackUrl(songs[0]), /音频地址/);
  assert.equal((await api.pic({ source: 'migu', id: 'https://migu.cn.example.com/a' })).url, '');
});
