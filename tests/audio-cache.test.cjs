const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { AudioCache } = require('../src/main/audio-cache');
const { audioName } = require('../src/main/audio-files');

test('状态轮询和未改变的收藏不重复访问文件，手动刷新可感知外部删除', async t => {
  const cache = make(t);
  const songs = Array.from({ length: 55 }, (_, i) => ({ ...track, id: String(i) }));
  let reads = 0;
  const lookup = cache.lookup.bind(cache);
  cache.lookup = p => { reads++; return lookup(p); };
  cache.syncFavorites(songs);
  await cache.idle();
  reads = 0;
  for (let i = 0; i < 40; i++) assert.equal(cache.status().ready, 55);
  cache.syncFavorites(structuredClone(songs));
  await cache.idle();
  assert.equal(reads, 0);
  const file = lookup(songs[0]).file;
  fs.unlinkSync(file);
  cache.retry();
  await cache.idle();
  assert.ok(lookup(songs[0]));
});

test('按歌名和歌手命名，重复曲目不覆盖，下载目录只展示音频', async t => {
  const cache = make(t);
  const song = { ...track, name: '晴天: Live?', artist: ['甲', '乙'] };
  const second = { ...song, id: '456' };
  cache.syncFavorites([song, second]);
  await cache.idle();
  assert.equal(path.basename(cache.lookup(song).file), '晴天 Live - 甲、乙.mp3');
  assert.equal(path.basename(cache.lookup(second).file), '晴天 Live - 甲、乙 (2).mp3');
  assert.equal(fs.readdirSync(cache.status().directory).length, 2);
  assert.equal(audioName({name: 'CON'}), '_CON');
  assert.equal(audioName({name: '歌', artist: '甲/乙'}), '歌 - 甲、乙');
});

test('旧下载按歌名和歌手移动到音乐目录，重复整理不产生副本', async t => {
  const cache = make(t);
  const key = cache.key(track);
  const original = path.join(cache.dir, key + '.mp3');
  fs.writeFileSync(original, 'music');
  fs.writeFileSync(path.join(cache.dir, key + '.json'), JSON.stringify({
    ...track, size: 5, type: 'audio/mpeg', ext: 'mp3', name: '晴天',
  }));
  const state = { favorites: [{ ...track, artist: ['甲'] }, { ...track, source: 'other', artist: ['乙'] }] };
  await cache.organize(state);
  await cache.organize(state);
  assert.deepEqual(fs.readdirSync(cache.musicDir), ['晴天 - 甲.mp3']);
  assert.equal(fs.existsSync(original), false);
  assert.equal(await (await cache.serve(new Request(cache.lookup(track).url))).text(), 'music');
});

test('FLAC 索引和旧 MP3 路径不一致时离线恢复，已有硬链接只保留音乐目录的文件', async t => {
  let requests = 0;
  const cache = make(t, async () => { requests++; throw Error('offline'); });
  fs.mkdirSync(cache.musicDir);
  const tracks = ['已整理', '未整理', '同大小不同文件'].map((name, id) => ({ ...track, name, id, br: '999' }));
  const originals = [];
  for (const song of tracks) {
    const key = cache.key(song);
    const filename = song.name + '.flac';
    const original = path.join(cache.dir, key + '.mp3');
    originals.push(original);
    fs.writeFileSync(original, 'fLaC1234');
    fs.writeFileSync(path.join(cache.dir, key + '.json'), JSON.stringify({
      ...song, ext: 'flac', type: 'audio/flac', size: 8, filename,
    }));
    if (song.id === 0) fs.linkSync(original, path.join(cache.musicDir, filename));
    if (song.id === 2) fs.writeFileSync(path.join(cache.musicDir, filename), 'fLaC5678');
  }
  cache.syncFavorites(tracks, '999');
  await Promise.all([cache.idle(), cache.organize({ favorites: tracks })]);
  await cache.organize({});
  assert.equal(requests, 0);
  assert.equal(cache.status().ready, 3);
  assert.equal(fs.readdirSync(cache.musicDir).length, 3);
  assert.deepEqual(originals.map(file => fs.existsSync(file)), [false, false, true]);
  assert.equal(fs.readFileSync(cache.lookup(tracks[1]).file, 'utf8'), 'fLaC1234');
  assert.equal(fs.readFileSync(originals[2], 'utf8'), 'fLaC1234');
});

test('持续临时错误最多自动重试三次，重复保存不会重新触发，手动重试可恢复', async t => {
  let calls = 0;
  const cache = make(t, async () => {
    if (++calls <= 4) return new Response('', { status: 503 });
    return new Response('ok', { headers: { 'Content-Type': 'audio/mpeg' } });
  });
  cache.syncFavorites([track]);
  await cache.idle();
  cache.syncFavorites([track]);
  await cache.idle();
  assert.equal(calls, 4);
  assert.equal(cache.status().retrying, 0);
  assert.equal(cache.status().failed, 1);
  assert.equal(cache.status().waitSeconds, 0);
  cache.retry();
  await cache.idle();
  assert.equal(cache.status().ready, 1);
});

test('Embeat 按官网仅在线播放，收藏跳过音频下载并明确计数', async t => {
  let calls = 0;
  const cache = make(t, async () => { calls++; return new Response('audio'); });
  cache.syncFavorites([{...track, source:'embeat'}, track], '320'); await cache.idle();
  assert.equal(calls, 1);
  assert.equal(cache.status().total, 1);
  assert.equal(cache.status().streamOnly, 1);
  await assert.rejects(cache.ensure({...track,source:'embeat'}), /仅支持在线播放/);
});

test('新增代理音源完整Range下载，TIDAL实际格式保存为M4A', async t => {
  const cache = make(t, async (_url, options) => {
    assert.equal(options.headers.Range, 'bytes=0-');
    assert.equal(options.headers.Referer, 'https://music.gdstudio.org/');
    return new Response('mp4-audio', {status:206, headers:{'Content-Type':'audio/mp4','Content-Range':'bytes 0-8/9'}});
  });
  assert.equal((await cache.ensure({...track,source:'tidal'})).ext, 'm4a');
});

test('HTTP 音频不发送 HTTPS Referer，避免 Chromium 在发出请求前拒绝降级来源', async t => {
  const cache = make(t, async (_url, options) => {
    assert.equal(options.headers.Referer, undefined);
    return new Response('audio', {headers:{'Content-Type':'audio/mpeg'}});
  });
  cache.resolver = async () => ({url:'http://127.0.0.1/song.mp3'});
  assert.equal((await cache.ensure(track)).size, 5);
});
const track = { source: 'netease', id: '123', br: '320' };

test('最高音质仅在缺少该档时逐级回退，成功后只保存一份并跨音质离线复用', async t => {
  const requests = [];
  let transfers = 0;
  const cache = make(t, async () => {
    transfers++;
    return new Response('fixture', { headers: { 'Content-Type': 'audio/mpeg' } });
  });
  cache.resolver = async ({ br }) => {
    requests.push(br);
    if (br === '999') throw Object.assign(Error('没有此档'), { trackOnly: true });
    if (br === '740') return { url: '' };
    return { url: 'https://example.test/fixture', br, actualBr: 256 };
  };
  const song = { ...track, downloadQuality: 'highest' };
  cache.syncFavorites([song], '128');
  await cache.idle();
  assert.deepEqual(requests, ['999', '740', '320']);
  assert.equal(transfers, 1);
  assert.equal(cache.status().ready, 1);
  assert.equal(fs.readdirSync(cache.musicDir).length, 1);
  const reopened = new AudioCache(cache.dir, () => { throw Error('offline'); });
  reopened.syncFavorites([song], '740');
  await reopened.idle();
  assert.equal(reopened.status().ready, 1);
  assert.equal((await reopened.resolve({ ...track, br: '192' })).actualBr, 256);
});

test('收藏时的固定音质不受播放切换影响，已有其他档的完整缓存不重下', async t => {
  const cache = make(t);
  const requested = [];
  cache.resolver = async ({ br }) => {
    requested.push(br);
    return { url: 'https://example.test/fixed.mp3', br };
  };
  const song = { ...track, downloadQuality: '192' };
  cache.syncFavorites([song], '320');
  await cache.idle();
  cache.syncFavorites([song], '999');
  await cache.idle();
  cache.syncFavorites([{ ...song, downloadQuality: 'highest' }], '128');
  await cache.idle();
  assert.deepEqual(requested, ['192']);
  assert.equal(cache.status().ready, 1);
  assert.equal(fs.readdirSync(cache.musicDir).length, 1);
  assert.equal((await cache.resolve({ ...track, br: '999' })).br, '192');
});

test('快速取消后改成手选 999 再收藏，原任务不再尝试低档', async t => {
  const cache = make(t);
  const requested = [];
  cache.resolver = async ({ br }) => {
    requested.push(br);
    if (requested.length === 1) {
      await Promise.resolve();
      cache.syncFavorites([]);
      cache.syncFavorites([{ ...track, downloadQuality: '999' }]);
    }
    throw Object.assign(Error('无此档位'), { trackOnly: true });
  };
  cache.syncFavorites([{ ...track, downloadQuality: 'highest' }]);
  await cache.idle();
  assert.deepEqual(requested, ['999', '999']);
  assert.equal(cache.status().failed, 1);
});

test('最高音质全部不可用仅尝试一轮，手动重试不改变固定档位', async t => {
  const cache = make(t);
  const requested = [];
  cache.resolver = async ({ br }) => {
    requested.push(br);
    throw Object.assign(Error('无此档位'), { trackOnly: true });
  };
  cache.syncFavorites([{ ...track, downloadQuality: 'highest' }]);
  await cache.idle();
  assert.deepEqual(requested, ['999', '740', '320', '192', '128']);
  assert.equal(cache.status().failed, 1);
  cache.syncFavorites([]);
  cache.syncFavorites([{ ...track, downloadQuality: '999' }]);
  await cache.idle();
  cache.retry();
  await cache.idle();
  assert.deepEqual(requested.slice(5), ['999', '999']);
});

test('最高音质遇到验证、限流或固定音质直连源不逐档请求', async t => {
  for (const [source, error, attempts] of [
    ['netease', { code: 'GD_VERIFICATION_REQUIRED' }, 1],
    ['netease', { status: 429 }, 4],
    ['kugou', { trackOnly: true }, 1],
  ]) {
    const cache = make(t);
    const requested = [];
    cache.resolver = async ({ br }) => {
      requested.push(br);
      throw Object.assign(Error('unavailable'), error);
    };
    cache.syncFavorites([{ ...track, source, downloadQuality: 'highest' }], '128');
    await cache.idle();
    assert.deepEqual(requested, Array(attempts).fill('999'));
    assert.equal(cache.status().ready, 0);
  }
});

test('验证期间只暂停官网任务，取消收藏和普通失败不会被验证恢复', async t => {
  const cache = make(t);
  const requested = [];
  let verified = false;
  const other = { ...track, id: 'other', source: 'tidal' };
  const direct = { ...track, id: 'direct', source: 'kugou' };
  const fail = { ...track, id: 'fail' };
  const restricted = { ...track, id: 'restricted', access: 'VIP' };
  cache.resolver = async p => {
    requested.push(p.id);
    if (p.id === 'fail') throw new Error('普通失败');
    if (p.source !== 'kugou' && !verified) throw Object.assign(new Error('请验证'), { code: 'GD_VERIFICATION_REQUIRED' });
    return { url: 'https://example.test/fixture', br: p.br };
  };
  cache.syncFavorites([fail, track, other, direct, restricted]);
  await cache.idle();
  assert.deepEqual(requested, ['fail', track.id, 'direct']);
  assert.equal(cache.status().waitingVerification, 2);
  assert.equal(cache.status().ready, 1);
  assert.equal(cache.status().failed, 1);
  assert.equal(cache.status().restricted, 1);
  assert.equal(cache.status().retrying, 0);
  cache.syncFavorites([other, direct, fail, restricted]);
  await cache.idle();
  assert.equal(cache.status().waitingVerification, 1);
  assert.equal(requested.length, 3);
  verified = true;
  cache.resumeAfterVerification();
  cache.resumeAfterVerification();
  await cache.idle();
  assert.deepEqual(requested, ['fail', track.id, 'direct', 'other']);
  assert.equal(cache.status().ready, 2);
  assert.equal(cache.status().waitingVerification, 0);
  assert.equal(cache.status().failed, 1);
});

test('验证后再过期时停下等待本人处理，反复点击普通重试不会绕过验证', async t => {
  const cache = make(t);
  let blocked = true, attempts = 0;
  cache.resolver = async () => {
    attempts++;
    if (blocked) throw Object.assign(Error('请验证'), { code: 'GD_VERIFICATION_REQUIRED' });
    return { url: 'https://example.test/fixture', br: 320 };
  };
  cache.syncFavorites([track]);
  await cache.idle();
  cache.retry();
  await cache.idle();
  assert.equal(attempts, 1);
  assert.equal(cache.status().waitingVerification, 1);
  cache.resumeAfterVerification();
  await cache.idle();
  assert.equal(attempts, 2);
  assert.equal(cache.status().waitingVerification, 1);
  blocked = false;
  cache.resumeAfterVerification();
  await cache.idle();
  assert.equal(attempts, 3);
  assert.equal(cache.status().ready, 1);
  assert.equal(cache.status().waitingVerification, 0);
});

test('启动时分批检查已缓存的收藏，每首只检查一次', async t => {
  const cache = make(t);
  const tracks = Array.from({ length: 55 }, (_, id) => ({ ...track, id }));
  let reads = 0;
  cache.lookup = () => { reads++; return { cached: true }; };
  cache.syncFavorites(tracks);
  assert.ok(reads < tracks.length);
  await cache.idle();
  assert.equal(reads, tracks.length);
});

test('分批检查中修改收藏后只处理最新列表', async t => {
  const cache = make(t);
  const jobs = [];
  cache.ensure = async p => { jobs.push(p.id); };
  cache.syncFavorites(Array.from({ length: 50 }, (_, id) => ({ ...track, id })));
  cache.syncFavorites([track]);
  await cache.idle();
  assert.deepEqual(jobs, [track.id]);
});
test('默认保留缓存，显式取消只删除对应音源所有音质及旧文件', async t => {
  const cache = make(t);
  const song = { ...track, name: '同名', artist: ['歌手'] };
  const other = { ...song, source: 'kugou' };
  const high = { ...song, br: '999' };
  cache.syncFavorites([song, other]);
  await cache.idle();
  const file = cache.lookup(song).file;
  const legacy = path.join(cache.dir, cache.key(song) + '.mp3');
  fs.linkSync(file, legacy);
  const highFile = (await cache.ensure(high)).file;
  cache.syncFavorites([]);
  await cache.idle();
  assert.ok(cache.lookup(song) && cache.lookup(high));
  cache.syncFavorites([other], '320', song);
  await cache.idle();
  for (const name of [file, highFile, legacy, path.join(cache.dir, cache.key(song) + '.json')]) {
    assert.equal(fs.existsSync(name), false);
  }
  assert.ok(cache.lookup(other));
});

test('索引路径越界或音频大小已变化时保留文件并报告错误', async t => {
  const cache = make(t);
  const song = await cache.ensure(track);
  const index = path.join(cache.dir, cache.key(track) + '.json');
  const original = JSON.parse(fs.readFileSync(index, 'utf8'));
  const other = path.join(cache.dir, 'other.mp3');
  fs.copyFileSync(song.file, other);
  fs.writeFileSync(index, JSON.stringify({ ...original, filename: '../other.mp3' }));
  assert.throws(() => cache.syncFavorites([], '320', track), /路径无效/);
  assert.ok(fs.existsSync(other));
  fs.writeFileSync(index, JSON.stringify(original));
  fs.appendFileSync(song.file, 'changed');
  assert.throws(() => cache.syncFavorites([], '320', track), /已被替换/);
  assert.ok(fs.existsSync(song.file));
  await cache.idle();
});

test('取消喜欢不会让已开始解析的任务写回或重试，再次喜欢可正常下载', async t => {
  const cache = make(t);
  let finish;
  cache.resolver = () => new Promise(resolve => { finish = resolve; });
  cache.syncFavorites([track]);
  cache.syncFavorites([], '320', track);
  finish({ url: 'https://example.test/late' });
  await cache.idle();
  assert.deepEqual(fs.readdirSync(cache.dir), []);
  assert.equal(cache.retries.size + cache.failures.size, 0);
  cache.resolver = async () => ({ url: 'https://example.test/new' });
  cache.syncFavorites([track]);
  await cache.idle();
  assert.ok(cache.lookup(track));
});

test('取消喜欢时中止音频流并移除临时文件', async t => {
  let started;
  const ready = new Promise(resolve => { started = resolve; });
  const cache = make(t, async (_, options) => new Response(new ReadableStream({
    pull() { started(options.signal); },
  })));
  cache.syncFavorites([track]);
  const signal = await ready;
  cache.syncFavorites([], '320', track);
  await cache.idle();
  assert.ok(signal.aborted);
  assert.deepEqual(fs.readdirSync(cache.dir), []);
  assert.equal(cache.retries.size + cache.failures.size, 0);
});

function make(t, fetcher = async () => new Response('audio-bytes', { headers: { 'Content-Type': 'audio/mpeg' } })) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-audio-test-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const cache = new AudioCache(dir, async p => ({ url: 'https://example.test/song', br: p.br }), fetcher);
  let now = 1000000;
  cache.now = () => now;
  cache.sleep = async ms => { now += ms; };
  return cache;
}

for (const status of [403,410]) test(`失效链接 HTTP ${status} 仅刷新一次并保存新音频`, async t => {
  const urls=[],options=[];
  const cache=make(t,async url => {urls.push(url);return url.endsWith('old.mp3') ? new Response('',{status}) : new Response('fresh-audio',{headers:{'Content-Type':'audio/mpeg'}});});
  cache.resolver=async (_p,opt) => {options.push(opt);return {url:`https://example.test/${opt.refresh ? 'fresh' : 'old'}.mp3`};};
  const saved=await cache.ensure(track);
  assert.equal(fs.readFileSync(saved.file,'utf8'),'fresh-audio');
  assert.deepEqual(urls,['https://example.test/old.mp3','https://example.test/fresh.mp3']);
  assert.equal(options[1].background,true);
  assert.equal(options[1].refresh,true);
});

test('持续403有次数限制，手动重试强制重新解析且不重复下载完整文件',async t => {
  let allowed=false; const options=[];let downloads=0;
  const cache=make(t,async () => {downloads++;return allowed ? new Response('good-audio',{headers:{'Content-Type':'audio/mpeg'}}) : new Response('',{status:403});});
  cache.resolver=async (_p,opt) => {options.push(opt);return {url:'https://example.test/song.mp3'};};
  cache.syncFavorites([track]);await cache.idle();
  assert.equal(cache.status().failed,1);
  assert.equal(downloads,2);
  allowed=true;cache.retry();await cache.idle();
  assert.equal(cache.status().ready,1);
  assert.equal(options.at(-1).refresh,true);
  const previous=downloads;
  await cache.resolve({...track,refresh:true});cache.retry();await cache.idle();
  assert.equal(downloads,previous);
});

test('播放请求可刷新远程URL，仍优先使用完整本地文件',async t => {
  const cache=make(t);let options;
  cache.resolver=async (_p,opt) => {options=opt;return {url:'https://example.test/new.mp3'};};
  await cache.resolve({...track,refresh:true});
  assert.equal(options.refresh,true);
  await cache.ensure(track);
  cache.resolver=async () => {throw Error('不应解析完整缓存');};
  assert.equal((await cache.resolve({...track,refresh:true})).cached,true);
});

test('较大无损文件流式保存，不再被256MB限制拒绝', async t => {
  const total = 256 * 1024 * 1024 + 1;
  let remaining = total;
  const chunk = Buffer.alloc(1024 * 1024, 1);
  const cache = make(t, async () => new Response(new ReadableStream({ pull(controller) {
    if (!remaining) return controller.close();
    const bytes = Math.min(remaining, chunk.length); remaining -= bytes;
    controller.enqueue(chunk.subarray(0, bytes));
  } }), { headers: { 'Content-Type': 'audio/flac', 'Content-Length': String(total) } }));
  const saved = await cache.ensure({...track,br:'999'});
  assert.equal(saved.size, total);
  assert.equal(fs.statSync(saved.file).size, total);
});

test('新增音频格式保存后重启仍能离线读取', async t => {
  for (const ext of ['aac','ape','alac','aiff','aif']) {
    const cache = make(t, async () => new Response('audio', { headers: {'Content-Type':'application/octet-stream'} }));
    cache.resolver = async () => ({url:`https://example.test/song.${ext}`});
    const saved = await cache.ensure(track);
    assert.equal(saved.ext, ext);
    const offline = new AudioCache(cache.dir, () => { throw Error('offline'); });
    assert.equal((await offline.resolve(track)).ext, ext);
  }
});

test('持续传输的慢速文件不受总时长限制，无进度时超时并允许重试', async t => {
  const cache = make(t, async (_url, options) => new Response(new ReadableStream({ start(controller) {
    options.signal.addEventListener('abort', () => controller.error(options.signal.reason), {once:true});
  } }), {headers:{'Content-Type':'audio/mpeg'}}));
  cache.inactivityTimeoutMs = 40;
  let guard;
  try {
    await assert.rejects(Promise.race([cache.ensure(track), new Promise((_, reject) => {
      guard=setTimeout(() => reject(Error('没有按无进度超时退出')), 500);
    })]), err => err.name === 'TimeoutError' && err.retryable);
  } finally { clearTimeout(guard); }
  cache.fetcher = async (_url, options) => {
    let sent=0;
    return new Response(new ReadableStream({ async pull(controller) {
      await new Promise(r=>setTimeout(r,15));
      if(options.signal.aborted) return controller.error(options.signal.reason);
      if(sent++ < 6) controller.enqueue(Buffer.from('audio')); else controller.close();
    } }), {headers:{'Content-Type':'audio/mpeg'}});
  };
  const saved = await cache.ensure(track);
  assert.equal(saved.size, 30);
});

test('FLAC 文件头优先于服务器错误的 MP3 类型，并兼容之前保存错后缀的缓存', async t => {
  const body = Buffer.from('fLaC-lossless-audio');
  const cache = make(t, async () => new Response(new ReadableStream({ start(controller) {
    controller.enqueue(body.subarray(0, 2)); controller.enqueue(body.subarray(2)); controller.close();
  } }), { headers: { 'Content-Type': 'audio/mpeg; charset=UTF-8' } }));
  const p = { ...track, br: '999' };
  const downloaded = await cache.ensure(p);
  assert.equal(downloaded.ext, 'flac');
  assert.equal(downloaded.type, 'audio/flac');
  assert.deepEqual(fs.readFileSync(downloaded.file), body);
  const key = cache.key(p);
  fs.renameSync(downloaded.file, path.join(cache.dir, key + '.mp3'));
  fs.writeFileSync(path.join(cache.dir, key + '.json'), JSON.stringify({ size: body.length, type: 'audio/mpeg', ext: 'mp3', br: 999 }));
  const offline = new AudioCache(cache.dir, () => { throw Error('offline'); });
  const restored = await offline.resolve(p);
  assert.equal(restored.ext, 'flac');
  assert.equal(restored.type, 'audio/flac');
  assert.equal((await offline.serve(new Request(restored.url))).headers.get('content-type'), 'audio/flac');
});
test('收藏自动下载且重启离线命中，相同歌曲不同音质分开保存', async t => {
  const cache = make(t);
  cache.syncFavorites([track], '320');
  await cache.idle();
  assert.equal(cache.status().ready, 1);
  const restarted = new AudioCache(cache.dir, () => { throw Error('offline'); });
  assert.match((await restarted.resolve(track)).url, /^app:\/\/bundle\/audio-cache\//);
  assert.equal(restarted.lookup({ ...track, br: '999' }), null);
});
test('重复下载合并且本地支持 Range 拖动播放', async t => {
  let calls = 0;
  const cache = make(t, async () => { calls++; return new Response('0123456789', { headers: { 'Content-Type': 'audio/mpeg' } }); });
  await Promise.all([cache.ensure(track), cache.ensure(track)]);
  assert.equal(calls, 1);
  const url = cache.lookup(track).url;
  const res = await cache.serve(new Request(url, { headers: { Range: 'bytes=3-6' } }));
  assert.equal(res.status, 206);
  assert.equal(await res.text(), '3456');
  assert.equal((await cache.serve(new Request(url, { headers: { Range: 'bytes=100-' } }))).status, 416);
});

test('油管下载请求完整Range，响应是完整WebM才发布为离线文件', async t => {
  const cache = make(t, async (_url, options) => {
    assert.equal(options.headers.Range, 'bytes=0-');
    return new Response('webm-audio', { status: 206, headers: { 'Content-Type': 'audio/webm', 'Content-Range': 'bytes 0-9/10' } });
  });
  const p = { ...track, source: 'ytmusic' };
  assert.equal((await cache.ensure(p)).ext, 'webm');
  const bad = make(t, async () => new Response('part', { status: 206,
    headers: { 'Content-Type': 'audio/webm', 'Content-Range': 'bytes 0-3/10' } }));
  await assert.rejects(bad.ensure(p), /完整/);
  assert.equal(bad.lookup(p), null);
});
test('下载失败不留下可播放的半文件，重试后可恢复', async t => {
  const cache = make(t, async () => new Response('<html>error</html>', { headers: { 'Content-Type': 'text/html' } }));
  cache.syncFavorites([track], '320');
  await cache.idle();
  assert.equal(cache.status().failed, 1);
  assert.equal(cache.lookup(track), null);
  assert.equal(fs.readdirSync(cache.dir).length, 0);
  cache.fetcher = async () => new Response('audio', { headers: { 'Content-Type': 'audio/mpeg' } });
  cache.retry();
  await cache.idle();
  assert.equal(cache.status().ready, 1);
});

test('503 自动退避再下载，临时错误不计为永久失败', async t => {
  const cache = make(t);
  let now = 1000000, attempts = 0;
  cache.now = () => now;
  cache.sleep = async ms => { now += ms; };
  cache.fetcher = async () => {
    if (++attempts === 1) return new Response('', { status: 503, headers: { 'Retry-After': '45' } });
    assert.ok(now >= 1045000);
    return new Response('audio', { headers: { 'Content-Type': 'audio/mpeg' } });
  };
  cache.syncFavorites([track], '320');
  await cache.idle();
  assert.equal(cache.status().ready, 1);
  assert.equal(cache.status().failed, 0);
  assert.equal(attempts, 2);
});

test('音频流超时会清理半文件并退避重试', async t => {
  let attempts = 0;
  const cache = make(t, async () => {
    if (++attempts === 1) return new Response(new ReadableStream({ start(controller) {
      controller.enqueue(new Uint8Array([1, 2, 3]));
      controller.error(new DOMException('download timeout', 'TimeoutError'));
    } }), { headers: { 'Content-Type': 'audio/mpeg' } });
    assert.equal(fs.readdirSync(cache.dir).length, 0);
    return new Response('audio', { headers: { 'Content-Type': 'audio/mpeg' } });
  });
  cache.syncFavorites([track], '320');
  await cache.idle();
  assert.equal(cache.status().ready, 1);
  assert.equal(cache.status().failed, 0);
  assert.equal(attempts, 2);
});

test('下载队列逐首间隔至少8秒', async t => {
  const cache = make(t);
  let now = 1000000;
  const started = [];
  cache.now = () => now;
  cache.sleep = async ms => { now += ms; };
  cache.fetcher = async () => { started.push(now); return new Response('audio', { headers: { 'Content-Type': 'audio/mpeg' } }); };
  cache.syncFavorites([track, { ...track, id: '456' }], '320');
  await cache.idle();
  assert.equal(started.length, 2);
  assert.ok(started[1] - started[0] >= 8000);
  assert.equal(cache.status().ready, 2);
});

test('临时失败转为永久失败后清除旧重试，不重复排队', async t => {
  let requests = 0;
  const cache = make(t, async () => {
    requests++;
    return new Response('', { status: requests === 2 ? 404 : 503 });
  });
  cache.syncFavorites([track]);
  await cache.idle();
  assert.equal(requests, 2);
  assert.equal(cache.status().failed, 1);
  assert.equal(cache.retries.size, 0);
});

test('等待队列中其余文件不每秒重复扫描，到达任务时仍复核本地文件', async t => {
  const cache = make(t);
  const songs = Array.from({ length: 12 }, (_, i) => ({ ...track, id: String(i) }));
  let reads = 0;
  const lookup = cache.lookup.bind(cache);
  cache.lookup = (...args) => { reads++; return lookup(...args); };
  cache.syncFavorites(songs);
  await cache.idle();
  assert.equal(cache.status().ready, 12);
  // 整批扫描一次、轮到该曲复核一次、保存后校验一次。
  assert.equal(reads, songs.length * 3);
});

test('等待期间取消收藏不会下载已取消的任务', async t => {
  const cache = make(t);
  let requests = 0;
  cache.sleep = async () => { cache.syncFavorites([], '320'); };
  cache.fetcher = async () => { requests++; return new Response('audio', { headers: { 'Content-Type': 'audio/mpeg' } }); };
  cache.syncFavorites([track, { ...track, id: '456' }], '320');
  await cache.idle();
  assert.equal(requests, 1);
});

test('429 遵守5分钟等待，期间重复保存不会绕过冷却', async t => {
  const cache = make(t);
  let now = 1000000, requests = 0, sawWaiting = false;
  cache.now = () => now;
  cache.sleep = async ms => {
    sawWaiting ||= cache.status().waitSeconds > 0 && cache.status().retrying === 1 && cache.status().failed === 0;
    cache.syncFavorites([track], '320');
    now += ms;
  };
  cache.fetcher = async () => {
    if (++requests === 1) return new Response('', { status: 429 });
    assert.ok(now >= 1300000);
    return new Response('audio', { headers: { 'Content-Type': 'audio/mpeg' } });
  };
  cache.syncFavorites([track], '320');
  await cache.idle();
  assert.equal(cache.status().ready, 1);
  assert.ok(sawWaiting);
});

test('单首持续503不会阻止其他歌曲在等待后下载', async t => {
  const cache = make(t);
  const order = [];
  cache.resolver = async p => {
    order.push(p.id);
    if (p.id === track.id) throw Object.assign(Error('busy'), { status: 503, retryable: true });
    cache.syncFavorites([{ ...track, id: '456' }], '320');
    return { url: 'https://example.test/song' };
  };
  cache.syncFavorites([track, { ...track, id: '456' }], '320');
  await cache.idle();
  assert.deepEqual(order, ['123', '456']);
  assert.equal(cache.status().ready, 1);
});
