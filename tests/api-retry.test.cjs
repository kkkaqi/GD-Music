const { test } = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const crypto = require('node:crypto');
const { createRequire } = require('node:module');
const { RequestGate, retryAfterMs } = require('../src/main/request-gate');
const apiFile = path.resolve(__dirname, '../src/main/api.js');
function setup(responses) {
  let now = 1000000;
  const gates = [];
  class Gate extends RequestGate {
    constructor() { super({ now: () => now, sleep: async ms => { now += ms; } }); gates.push(this); }
  }
  const nodeRequire = createRequire(apiFile);
  const calls = [];
  const context = { module: { exports: {} }, require: name => name === './request-gate' ? { RequestGate: Gate, retryAfterMs } : nodeRequire(name),
    Date, URL, URLSearchParams, AbortSignal, fetch: async url => { calls.push(url); return responses.shift(); } };
  vm.runInNewContext(fs.readFileSync(apiFile, 'utf8'), context);
  return { api: context.module.exports, gate: gates[0], calls };
}

test('刷新音频地址清除目标内存及磁盘缓存，并保留其他音质', async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-url-refresh-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const first = setup([]); let version = 0;
  first.api.initCache(dir);
  first.api.setWebsiteRequester(async p => Response.json({ url: `https://example.test/${p.br}-${++version}.mp3`, br: p.br }));
  const p = {source:'tidal',id:'refresh',br:'320'};
  const old = await first.api.trackUrl(p);
  const otherQuality = await first.api.trackUrl({...p,br:'128'});
  const fresh = await first.api.trackUrl(p, {refresh:true});
  assert.notEqual(fresh.url, old.url);
  assert.equal((await first.api.trackUrl({...p,br:'128'})).url, otherQuality.url);
  const restarted = setup([]);
  restarted.api.initCache(dir);
  restarted.api.setWebsiteRequester(async () => { throw Error('不应联网'); });
  assert.equal((await restarted.api.trackUrl(p)).url, fresh.url);
});

test('并发刷新同一地址只解析一次，仍消耗共享额度', async () => {
  const {api,gate} = setup([]); let calls = 0;
  api.setWebsiteRequester(async () => Response.json({url:`https://example.test/${++calls}.mp3`,br:320}));
  const p = {source:'tidal',id:'concurrent-refresh'};
  await api.trackUrl(p);
  const values = await Promise.all([api.trackUrl(p,{refresh:true}),api.trackUrl(p,{refresh:true}),api.trackUrl(p)]);
  assert.equal(calls,2);
  assert.ok(values.every(value => value.url === 'https://example.test/2.mp3'));
  assert.equal(gate.stamps.length,2);
});

test('刷新失败不能恢复旧磁盘链接，429 仍保留冷却', async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-url-refresh-error-'));
  t.after(() => fs.rmSync(dir, {recursive:true,force:true}));
  const {api,gate} = setup([]); let calls=0;
  api.initCache(dir);
  api.setWebsiteRequester(async () => ++calls === 1 ? Response.json({url:'https://example.test/old.mp3',br:320}) : new Response('',{status:429}));
  const p={source:'tidal',id:'refresh-error'};
  await api.trackUrl(p);
  await assert.rejects(api.trackUrl(p,{refresh:true}),err => err.status === 429);
  assert.equal(gate.waitMs(),300000);
  const restarted=setup([]); restarted.api.initCache(dir);
  restarted.api.setWebsiteRequester(async () => Response.json({url:'https://example.test/new.mp3',br:320}));
  assert.equal((await restarted.api.trackUrl(p)).url,'https://example.test/new.mp3');
});

test('后台下载导入解析ID失效时使用原始歌曲ID，保留同一音源和无损档位', async () => {
  const { api, calls } = setup([Response.json({ url: '', br: -1 }),
    Response.json({ url: 'https://example.test/song.flac', br: 999 })]);
  const result = await api.trackUrl({ source: 'joox', id: 'original==', url_id: 'stale-id', br: '999' }, { background: true });
  assert.equal(result.br, 999);
  assert.deepEqual(calls.map(url => new URL(url).searchParams.get('id')), ['stale-id', 'original==']);
  assert.ok(calls.every(url => new URL(url).searchParams.get('br') === '999'));
});

test('后台保留解析 ID 优先，在线播放限流和服务异常不触发 ID 回退', async () => {
  const good = setup([Response.json({ url: 'https://example.test/song.flac', br: 999 })]);
  await good.api.trackUrl({ id: 'original', url_id: 'valid', br: '999' }, { background: true });
  assert.equal(new URL(good.calls[0]).searchParams.get('id'), 'valid');
  assert.equal(good.calls.length, 1);
  for (const status of [429, 503, 521]) {
    const { api, calls } = setup([new Response('', { status })]);
    await assert.rejects(api.trackUrl({ id: 'original', url_id: 'stale', br: '999' }), err => err.status === status);
    assert.equal(calls.length, 1);
  }
});
test('API 503 保留重试信息及 Retry-After，并进入共享冷却', async () => {
  const { api, gate } = setup([new Response('', { status: 503, headers: { 'Retry-After': '90' } })]);
  await assert.rejects(api.trackUrl({ id: '1' }), err => err.status === 503 && err.retryable && err.retryAfterMs === 90000);
  assert.equal(gate.waitMs(), 90000);
});
test('公共接口 JSON 503 和 521 提供不同提示，遵守 Retry-After', async () => {
  for (const [code, reason] of [[503, /繁忙/], [521, /过载/]]) {
    const { api, calls, gate } = setup([Response.json({ code }, { headers: { 'Retry-After': '70' } })]);
    await assert.rejects(api.trackUrl({ id: 'track', url_id: 'legacy' }),
      err => err.status === code && reason.test(err.message) && err.retryable);
    assert.equal(gate.waitMs(), 70000);
    assert.equal(calls.length, 1);
  }
});

test('JSON 限流错误同样进入共享冷却', async () => {
  const { api, gate } = setup([new Response(JSON.stringify({ code: 429, msg: 'rate limit' }))]);
  await assert.rejects(api.trackUrl({ id: '1' }), err => err.status === 429 && err.retryAfterMs === 300000);
  assert.equal(gate.waitMs(), 300000);
});

test('空地址不缓存，手动重试能重新获取链接', async () => {
  const { api, calls } = setup([Response.json({ url: '', br: -1 }), Response.json({ url: 'https://example.test/song.mp3', br: 320 })]);
  await assert.rejects(api.trackUrl({ id: 'retry' }), /地址|音源/);
  assert.equal((await api.trackUrl({ id: 'retry' })).br, 320);
  assert.equal(calls.length, 2);
});

test('忽略旧版本留下的空地址磁盘缓存', async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-api-negative-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const key = new URLSearchParams({ types: 'url', source: 'joox', id: 'old', br: '320' }).toString();
  const hash = crypto.createHash('sha1').update(key).digest('hex');
  fs.mkdirSync(path.join(dir, hash.slice(0, 2)));
  fs.writeFileSync(path.join(dir, hash.slice(0, 2), hash + '.json'), JSON.stringify({ exp: Date.now() + 1200000, value: { url: '', br: -1 } }));
  const { api, calls } = setup([Response.json({ url: 'https://example.test/new.mp3', br: 320 })]);
  api.initCache(dir);
  assert.match((await api.trackUrl({ source: 'joox', id: 'old' })).url, /new.mp3/);
  assert.equal(calls.length, 1);
});

test('JOOX 后台按网页版解析同一 ID，合并请求并缓存成功结果', async () => {
  const { api, gate, calls } = setup([Response.json({ url: '', br: -1 })]);
  const webCalls = [];
  api.setWebsiteRequester(async params => { webCalls.push(params); return Response.json({ url: 'https://example.test/joox.mp3', br: 320, size: 13035086 }); });
  const p = { source: 'joox', id: 'dSn2AQbXo15kTOYNnJNDWw==', br: '320' };
  const results = await Promise.all([api.trackUrl(p, {background:true}), api.trackUrl(p, {background:true})]);
  assert.equal(results[0].size, 13035086);
  assert.equal(webCalls.length, 1);
  assert.equal(webCalls[0].id, p.id);
  assert.equal(webCalls[0].source, 'joox');
  assert.equal(gate.stamps.length, 1);
  await api.trackUrl(p, {background:true});
  assert.equal(calls.length, 0);
  assert.equal(webCalls.length, 1);
});

test('官网返回空音频时不重复调用同一官网接口，也不缓存失败', async () => {
  const { api, gate } = setup([]); let attempts = 0;
  api.setWebsiteRequester(async () => { attempts++; return Response.json({url:'',br:-1}); });
  await assert.rejects(api.trackUrl({source:'joox',id:'empty'}, {background:true}), /地址/);
  assert.equal(attempts, 1); assert.equal(gate.stamps.length, 1);
  await assert.rejects(api.trackUrl({source:'joox',id:'empty'}, {background:true}), /地址/);
  assert.equal(attempts, 2);
});

for (const source of ['tencent', 'kuwo', 'tidal', 'qobuz', 'apple', 'embeat']) {
  test(`${source} 搜索、音频、封面、歌词均沿用官网接口`, async () => {
    const { api, gate, calls } = setup([]), webCalls = [];
    api.setWebsiteRequester(async p => {
      webCalls.push(p);
      return Response.json(p.types === 'search' ? [{ id: 'original', url_id: 'media+/=', name: '歌', artist: ['歌手'], source }] :
        p.types === 'url' ? { url: '/cache/song.m4a', br: 128 } :
        p.types === 'pic' ? { url: '//example.test/pic.jpg' } : { lyric: '[00:00]原词', tlyric: '[00:00]译文' });
    });
    const [track] = await api.search({ source, name: '歌', count: 20 });
    assert.equal(track.url_id, 'media+/=');
    assert.equal((await api.trackUrl({ source, id: track.id, url_id: track.url_id })).url, 'https://music.gdstudio.org/cache/song.m4a');
    assert.equal(webCalls[1].id, 'media+/=');
    assert.equal((await api.pic({ source, id: 'pic' })).url, 'https://example.test/pic.jpg');
    assert.match((await api.lyric({ source, id: 'lyric' })).tlyric, /译文/);
    assert.equal(gate.stamps.length, 4);
    assert.equal(calls.length, 0);
  });
}

for (const source of ['netease', 'joox', 'bilibili']) {
  test(`${source} 搜索、在线地址、封面、歌词和专辑使用公共 API`, async () => {
    const { api, gate, calls } = setup([
      Response.json([{ id: 'original', url_id: 'media+/=', name: '歌', artist: ['歌手'], source }]),
      Response.json({ url: 'https://example.test/song.m4a', br: 128 }),
      Response.json({ url: 'https://example.test/pic.jpg' }),
      Response.json({ lyric: '[00:00]原词', tlyric: '[00:00]译文' }),
      Response.json([{ id: 'album-song', name: '歌', source: source + '_album' }]),
    ]);
    let webCalls = 0;
    api.setWebsiteRequester(async () => { webCalls++; throw Error('不应访问网页'); });
    const [track] = await api.search({ source, name: '歌' });
    assert.equal(track.url_id, 'media+/=');
    assert.equal((await api.trackUrl(track)).url, 'https://example.test/song.m4a');
    assert.equal((await api.pic({ source, id: 'pic' })).url, 'https://example.test/pic.jpg');
    assert.match((await api.lyric({ source, id: 'lyric' })).tlyric, /译文/);
    const [albumTrack] = await api.search({ source, name: '专辑', album: true });
    assert.equal(albumTrack.source, source);
    const params = calls.map(url => {
      assert.equal(new URL(url).hostname, 'music-api.gdstudio.xyz');
      return new URL(url).searchParams;
    });
    assert.deepEqual(params.map(p => p.get('types')), ['search','url','pic','lyric','search']);
    assert.deepEqual(params.slice(1,4).map(p => p.get('id')), ['original','pic','lyric']);
    assert.equal(params[4].get('source'), source + '_album');
    assert.equal(gate.stamps.length, 5);
    assert.equal(webCalls, 0);
  });
}

test('网页初始化失败不阻断公共 API，旧 ID 仅在空地址时回退', async () => {
  const { api, calls } = setup([Response.json({ url: '' }), Response.json({ url: 'https://example.test/ok.mp3' })]);
  api.setWebsiteRequester(async () => { throw Object.assign(Error('网页不可用'), { code: 'GD_UNAVAILABLE' }); });
  await assert.rejects(api.trackUrl({source:'ytmusic', id:'a'}), /网页不可用/);
  await assert.rejects(api.trackUrl({source:'ytmusic', id:'b'}), /网页暂不可用/);
  await api.trackUrl({source:'netease', id:'track', url_id:'legacy'});
  assert.deepEqual(calls.map(url => new URL(url).searchParams.get('id')), ['track', 'legacy']);
});

test('公共 API 与后台原通道不共用同一曲目的地址缓存', async () => {
  const { api, calls } = setup([Response.json({ url: 'https://example.test/public.mp3' })]);
  api.setWebsiteRequester(async () => Response.json({ url: 'https://example.test/website.mp3' }));
  const p = {source:'joox', id:'same'};
  assert.match((await api.trackUrl(p)).url, /public/);
  assert.match((await api.trackUrl(p,{background:true})).url, /website/);
  assert.match((await api.trackUrl(p)).url, /public/);
  assert.equal(calls.length, 1);
});

test('验证提示直达下载队列，未通过时不消耗额外官网额度，公共 API 和限流独立', async () => {
  const { api, gate, calls } = setup([Response.json({ url: 'https://example.test/public' })]);
  const song = { source: 'netease', id: 'pending' };
  const challenge = Object.assign(new Error('请验证'), { code: 'GD_VERIFICATION_REQUIRED' });
  let verified = false, attempts = 0;
  api.setWebsiteRequester(async () => {
    attempts++;
    if (!verified) throw challenge;
    return Response.json({ url: 'https://example.test/allowed' });
  }, () => { if (attempts && !verified) throw challenge; });
  await assert.rejects(api.trackUrl(song, { background: true }), { code: challenge.code });
  await assert.rejects(api.trackUrl(song, { background: true }), { code: challenge.code });
  assert.equal(attempts, 1);
  assert.equal(gate.stamps.length, 1);
  assert.equal((await api.trackUrl(song)).url, 'https://example.test/public');
  assert.equal(calls.length, 1);
  verified = true;
  gate.defer(10000);
  api.websiteVerified();
  assert.ok(gate.waitMs() >= 10000);
  assert.equal((await api.trackUrl(song, { background: true })).url, 'https://example.test/allowed');
  assert.equal(attempts, 2);
});

test('普通 403 不弹验证，成功验证后解除网页初始化临时错误', async () => {
  const { api } = setup([]);
  const song = { source: 'netease', id: 'plain' };
  const steps = [new Response('', { status: 403 }), null, Response.json({ url: 'https://example.test/allowed' })];
  api.setWebsiteRequester(async () => {
    const step = steps.shift();
    if (!step) throw Object.assign(new Error('网页未就绪'), { code: 'GD_UNAVAILABLE' });
    return step;
  });
  await assert.rejects(api.trackUrl(song, { background: true }), { status: 403 });
  await assert.rejects(api.trackUrl(song, { background: true }), { code: 'GD_UNAVAILABLE' });
  await assert.rejects(api.trackUrl(song, { background: true }), /暂不可用/);
  api.websiteVerified();
  assert.equal((await api.trackUrl(song, { background: true })).url, 'https://example.test/allowed');
});

test('官网专辑搜索使用 search_album 类型和原始音源，缺省音源补回搜索结果', async () => {
  const { api, calls } = setup([]); let requested;
  api.setWebsiteRequester(async p => { requested = p; return Response.json([{ id: 'album-song', name: '歌' }]); });
  const [track] = await api.search({ source: 'tidal', name: '25 Adele', album: true });
  assert.equal(requested.types, 'search_album');
  assert.equal(requested.source, 'tidal');
  assert.equal(track.source, 'tidal');
  assert.equal(calls.length, 0);
});

test('网页版回退同样遵守 429 冷却，不把限流解释成无音源', async () => {
  const { api, gate } = setup([Response.json({ url: '' })]);
  api.setWebsiteRequester(async () => new Response('', { status: 429, headers: { 'Retry-After': '400' } }));
  await assert.rejects(api.trackUrl({ source: 'joox', id: 'limited' }, {background:true}), err => err.status === 429 && err.retryable);
  assert.equal(gate.waitMs(), 400000);
});

test('油管的搜索、播放、封面和歌词直接使用官网接口，共享额度及成功缓存', async () => {
  const { api, gate, calls } = setup([]), webCalls = [];
  api.setWebsiteRequester(async params => {
    webCalls.push(params);
    return Response.json(params.types === 'search' ? [{ id: 'video', name: '晴天', artist: ['周杰倫'], source: 'ytmusic' }] :
      params.types === 'url' ? { url: 'cache/song.webm', br: 135, size: 5086328 } :
      params.types === 'pic' ? { url: '/cache/cover.jpg' } : { lyric: '[00:00]测试歌词', tlyric: '' });
  });
  const tracks = await api.search({ source: 'ytmusic', name: '晴天', count: 20 });
  assert.equal(tracks[0].source, 'ytmusic');
  assert.equal((await api.trackUrl({ source: 'ytmusic', id: 'video' })).url, 'https://music.gdstudio.org/cache/song.webm');
  assert.equal((await api.pic({ source: 'ytmusic', id: 'video' })).url, 'https://music.gdstudio.org/cache/cover.jpg');
  assert.match((await api.lyric({ source: 'ytmusic', id: 'video' })).lyric, /测试歌词/);
  await api.search({ source: 'ytmusic', name: '晴天', count: 20 });
  assert.equal(webCalls.length, 4);
  assert.equal(gate.stamps.length, 4);
  assert.equal(calls.length, 0);
});

test('油管无效代理占位地址不缓存，重试能重新解析', async () => {
  const { api } = setup([]); let attempts = 0;
  api.setWebsiteRequester(async () => Response.json(++attempts === 1 ?
    { url: 'https://music-proxy.gdstudio.org/', br: -1, size: 0 } :
    { url: 'https://example.test/song.webm', br: 135 }));
  await assert.rejects(api.trackUrl({ source: 'ytmusic', id: 'video' }), /地址|音源/);
  assert.match((await api.trackUrl({ source: 'ytmusic', id: 'video' })).url, /song.webm/);
  assert.equal(attempts, 2);
});
