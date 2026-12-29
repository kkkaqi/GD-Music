const test = require('node:test');
const assert = require('node:assert/strict');
const { setup, ok, track } = require('./helpers/renderer.cjs');
const { AudioCache } = require('../src/main/audio-cache');
const catalog = require('../src/main/catalog');
const api = require('../src/main/api');

test('GD 限流且备用目录也失败时，保留限流状态和冷却时间供自动排序使用', async t => {
  const Gate = require('../src/main/request-gate').RequestGate;
  t.mock.method(Gate.prototype, 'acquire', async () => {});
  t.mock.method(Gate.prototype, 'defer', () => {});
  t.mock.method(global, 'fetch', async () => new Response('', { status: 429, headers: { 'Retry-After': '420' } }));
  t.mock.method(catalog, 'search', async () => { throw Error('目录暂不可用'); });
  await assert.rejects(api.search({ source: 'netease', name: '模拟限流和备用目录故障' }), error => {
    assert.match(error.message, /备用目录查询失败/);
    assert.equal(error.status, 429);
    assert.equal(error.retryAfterMs, 420000);
    return true;
  });
});

test('GD 空结果才查备用目录，恢复后优先返回 GD，保留 VIP 和音频 ID', async t => {
  t.mock.method(require('../src/main/request-gate').RequestGate.prototype, 'acquire', async () => {});
  let publicCalls = 0, websiteCalls = 0;
  api.setWebsiteRequester(async () => { websiteCalls++; throw Error('不应访问网页'); });
  t.after(() => api.setWebsiteRequester(null));
  const fetch = t.mock.method(global, 'fetch', async url => {
    if (new URL(url).hostname === 'music-api.gdstudio.xyz') return Response.json(++publicCalls === 1 ? [] :
      [{ id: 2, name: '平台结果', url_id: 'original', vip: true }]);
    assert.equal(new URL(url).searchParams.get('s'), '词 & 歌手');
    return Response.json({ code: 200, result: { songs: [
      { id: 3, name: '付费', fee: 4 }, { id: 4, name: '会员', fee: 1 }, { id: 5, name: '标准', fee: 8 },
    ] } });
  });
  const query = { source: 'netease', name: '词 & 歌手' };
  const results = await api.search(query);
  assert.deepEqual(results.map(r => r.access), ['付费', 'VIP', undefined]);
  assert.equal(results[0].catalog, '网易云目录');
  const [second] = await api.search(query);
  assert.equal(second.url_id, 'original');
  assert.equal(second.access, 'VIP');
  assert.equal(second.catalog, undefined);
  assert.equal(fetch.mock.callCount(), 3);
  assert.equal(publicCalls, 2);
  await assert.rejects(api.trackUrl(second), /播放限制/);
  assert.equal(fetch.mock.callCount(), 3);
  assert.equal(websiteCalls, 0);
});

test('GD 异常时备用结果合并并发请求，不跨专辑和分页', async t => {
  t.mock.method(require('../src/main/request-gate').RequestGate.prototype, 'acquire', async () => {});
  api.setWebsiteRequester(async () => { throw Error('offline'); });
  t.after(() => api.setWebsiteRequester(null));
  const fetch = t.mock.method(global, 'fetch', async () => Response.json({
    results: [{ trackId: 7, trackName: '单曲', artistName: '甲', previewUrl: 'ignored' }],
  }));
  const q = { source: 'apple', name: '单曲' };
  const [one, two] = await Promise.all([api.search(q), api.search(q)]);
  assert.deepEqual(one, two);
  assert.equal(one[0].id, '7');
  assert.equal(one[0].previewUrl, undefined);
  assert.equal(one[0].source, q.source);
  await assert.rejects(api.search({ ...q, pages: 2 }), /网络连接失败/);
  await assert.rejects(api.search({ ...q, album: true }), /网络连接失败/);
  assert.equal(fetch.mock.callCount(), 1);
});

test('解析 HTML 目录和 B 站标题，忽略广告、无 ID 内容，拒绝错误页', async t => {
  const contents = [{ itemSectionRenderer: { contents: [{ ad: {} }, { videoRenderer: {
    videoId: 'video', title: { runs: [{ text: '标题' }] },
  } }] } }];
  const video = { contents: { twoColumnSearchResultsRenderer: { primaryContents: { sectionListRenderer: { contents } } } } };
  const replies = [
    new Response('<div class="ListItem"><div class="ListItem__title">标题</div><div class="ListItem__artists">乙 • 专辑</div>' +
      '<a data-eqho--modules--purchase-modal-launcher-url-value="/track/42"></a></div>'),
    new Response('var ytInitialData = ' + JSON.stringify(video) + ';</script>'),
    Response.json({ code: 0, data: { result: [{ bvid: 'BV1', title: '<em>标题</em>', is_pay: 1 }] } }),
    new Response('invalid', { status: 403 }),
  ];
  t.mock.method(global, 'fetch', async () => replies.shift());
  for (const [source, id] of [['qobuz', '42'], ['ytmusic', 'video'], ['bilibili', 'BV1']]) {
    const songs = await catalog.search({ name: '歌', source });
    assert.equal(songs.length, 1);
    assert.equal(songs[0].id, id);
    assert.equal(songs[0].name, '标题');
    if (source === 'bilibili') assert.equal(songs[0].access, '付费');
  }
  await assert.rejects(catalog.search({ source: 'qobuz', name: '歌' }), /403/);
});

test('同平台本地命中去重，不影响原收藏，不把其他平台的结果混入翻页', async () => {
  const { a } = setup({ search: async () => { throw Error('不可用'); } });
  a.S.source = 'tidal';
  const local = { ...track, source: 'tidal' };
  a.S.favorites = [track, local];
  a.S.recent = [local];
  await a.runSearch('测试 歌手');
  assert.equal(a.ui.search.tracks.length, 1);
  assert.equal(a.ui.search.tracks[0].source, 'tidal');
  assert.equal(a.ui.search.tracks[0].catalog, '仅本地曲库');
  assert.equal(local.catalog, undefined);
  assert.equal(a.ui.search.done, true);
});

test('跨平台推荐标记真实来源，下一次搜索仍然从原平台开始', async () => {
  const calls = [];
  const { a } = setup({ search: async ({source}) => {
    calls.push(source);
    if (source === 'embeat' && calls.length === 1) throw Error('GD 故障');
    return ok(Array.from({length: 20}, (_, i) => ({ ...track, id: String(i), source })));
  } });
  a.S.source = 'embeat';
  await a.runSearch('测试');
  assert.equal(a.ui.search.tracks[0].source, 'migu');
  assert.equal(a.ui.search.alternate, 'migu');
  assert.equal(a.ui.search.done, true);
  await a.runSearch('测试', { append: true });
  await a.runSearch('测试');
  assert.equal(a.ui.search.alternate, '');
  assert.equal(a.ui.search.done, false);
  assert.deepEqual(calls, ['embeat', 'migu', 'embeat']);
});

test('B站分区查询 412 时使用综合搜索，仅保留音乐视频和权限标识', async t => {
  const paths = [];
  t.mock.method(global, 'fetch', async url => {
    paths.push(new URL(url).pathname);
    if (paths.length === 1) return new Response('', {status:412});
    return Response.json({code:0,data:{result:[{result_type:'video',data:[
      {title:'广告',bvid:'',typename:'演奏'}, {title:'游戏',bvid:'BV1',typename:'游戏'},
      {title:'<em>曲目</em>',bvid:'BV2',typename:'演奏',is_pay:1},
    ]}]}});
  });
  const rows = await catalog.search({source:'bilibili', name:'曲目'});
  assert.deepEqual(paths, ['/x/web-interface/search/type','/x/web-interface/search/all/v2']);
  assert.deepEqual(rows.map(r => [r.id,r.name,r.access]), [['BV2','曲目','付费']]);
});

test('备用搜索保留真实音源，受限或失败时顺序尝试，禁止循环', async () => {
  const calls = [];
  const { a } = setup({ search: async ({source}) => {
    calls.push(source);
    if (source === 'tidal' || source === 'kugou') throw Error('服务故障');
    return ok([{ ...track, source, access:source === 'joox' ? 'VIP' : '' }]);
  }});
  a.S.source = 'tidal';
  await a.runSearch('示例');
  assert.deepEqual(calls, ['tidal','joox','kugou','migu']);
  assert.equal(a.ui.search.alternate, 'migu');
  assert.equal(a.ui.search.tracks[0].source, 'migu');
  assert.equal(a.S.source, 'tidal');
});

test('原平台页面仅接受白名单曲目 ID', () => {
  const {a} = setup();
  assert.equal(a.platformPage({source:'apple',id:'123?url=abc'}),'');
  assert.equal(a.platformPage({source:'embeat',id:'1'}),'');
  assert.equal(a.platformPage({source:'qobuz',id:'42'}),'https://open.qobuz.com/track/42');
  assert.equal(a.platformPage({source:'ytmusic',id:'ab-cd_12345'}),'https://music.youtube.com/watch?v=ab-cd_12345');
});

test('视频目录换源识别官方后缀，保留 Live 版本和原始记录', async () => {
  const video = { ...track, source:'ytmusic', name:'Artist - Song (Live) [Official Video]', artist:['Artist - Topic'] };
  const { a } = setup({
    url:async p => { if (p.source === 'ytmusic') throw Error('网页不可用'); return ok({url:'https://example.test/local'}); },
    search:async ({source}) => ok([{...track, source, name:'Song', artist:['Artist']},
      {...track, source, name:'Song (Live)', artist:['Artist']}]),
  });
  a.setQueue([video],0,false);
  await a.loadAndPlay();
  assert.equal(a.currentTrack.value.name,'Song (Live)');
  assert.equal(a.currentTrack.value.source,'kugou');
  assert.equal(video.artist[0],'Artist - Topic');
});

test('受限收藏不进入自动下载、手动下载和重试队列', async () => {
  const cache = new AudioCache('unused', () => assert.fail('不应解析'));
  const song = { ...track, access: 'VIP' };
  cache.syncFavorites([song]);
  await cache.worker;
  await assert.rejects(cache.ensure(song), /下载限制/);
  assert.equal(cache.status().restricted, 1);
  assert.equal(cache.status().total, 0);
  assert.equal(cache.status().retrying, 0);
});
