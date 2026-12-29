'use strict';

/**
 * GD 音乐台 API 客户端（主进程）
 * 文档：https://music-api.gdstudio.xyz
 * 许可：CC BY-NC 4.0 —— 仅供学习，禁止商用
 *
 * 职责：
 *  1. 统一发起请求（渲染进程不直接联网，规避 file:// 的跨域限制）
 *  2. 共享请求额度，10 秒内不超过 5 次、1 分钟内不超过 10 次
 *  3. 内存 + 磁盘两级缓存，减少重复请求
 *  4. 同一请求合并（in-flight dedupe）
 */

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { RequestGate, retryAfterMs } = require('./request-gate');
const musicSources = require('../shared/music-sources.json');
const direct = require('./direct-music');
const catalog = require('./catalog');
let websiteUnavailableUntil = 0;
const directSources = new Set(musicSources.filter(s => s.direct).map(s => s.value));
const publicSources = new Set(['netease', 'joox', 'bilibili']);
// 旧收藏和播放队列继续用原来的平台 ID，不能按新菜单位置重新解释。
const websiteSources = new Set([...musicSources.filter(s => !s.direct).map(s => s.value), 'spotify', 'tencent', 'kuwo']);
const gate = new RequestGate();

const BASE = 'https://music-api.gdstudio.xyz/api.php';
const SITE = 'https://music.gdstudio.xyz';
const WEBSITE = 'https://music.gdstudio.org/';
const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36';

const RATE_COOLDOWN_MS = 5 * 60 * 1000;

const TTL = {
  search: 6 * 60 * 60 * 1000,
  album: 6 * 60 * 60 * 1000,
  url: 20 * 60 * 1000,
  pic: 7 * 24 * 60 * 60 * 1000,
  lyric: 3 * 24 * 60 * 60 * 1000,
};

const mem = new Map(); // key -> { exp, value }
const inflight = new Map(); // key -> Promise

let cacheDir = null;
let websiteRequester = null;
let checkWebsiteSession = null;
let stats = { requests: 0, cacheHits: 0, errors: 0 };

function setWebsiteRequester(requester, checkSession) {
  websiteRequester = requester;
  checkWebsiteSession = checkSession;
}

function websiteVerified() {
  // 仅解除网页初始化失败的短暂等待，平台限流仍由 RequestGate 管理。
  websiteUnavailableUntil = 0;
}

function initCache(dir) {
  cacheDir = dir;
  gate.init(path.join(dir, 'rate-state.json'));
  try {
    fs.mkdirSync(cacheDir, { recursive: true });
  } catch {
    /* 缓存不可用不影响主流程 */
  }
}

function cacheFile(key) {
  if (!cacheDir) return null;
  const hash = crypto.createHash('sha1').update(key).digest('hex');
  return path.join(cacheDir, hash.slice(0, 2), hash + '.json');
}

function readDisk(key) {
  const file = cacheFile(key);
  if (!file) return null;
  try {
    const raw = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (!raw || typeof raw.exp !== 'number') return null;
    if (raw.exp < Date.now()) return null;
    return raw;
  } catch {
    return null;
  }
}

function writeDisk(key, exp, value) {
  const file = cacheFile(key);
  if (!file) return null;
  try {
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, JSON.stringify({ exp, value }));
  } catch {
    /* 磁盘写入失败时静默降级为纯内存缓存 */
  }
}

function buildQuery(params) {
  const usp = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v === undefined || v === null || v === '') continue;
    usp.set(k, String(v));
  }
  return usp.toString();
}

// 空链接只代表这次解析失败，不能把它缓存成歌曲长期不可用。
function cacheable(params, data) {
  if (params.types === 'search') return Array.isArray(data) && data.some(t => t?.id && t.name);
  if (params.types !== 'url') return true;
  if (typeof data?.url !== 'string' || !/^https?:\/\//i.test(data.url) || Number(data.br) < 0) return false;
  try {
    const url = new URL(data.url);
    return !(url.hostname === 'music-proxy.gdstudio.org' && url.pathname === '/');
  } catch { return false; }
}

function remember(key, ttl, data) {
  const exp = Date.now() + ttl;
  mem.set(key, { exp, value: data });
  writeDisk(key, exp, data);
  if (mem.size > 400) mem.delete(mem.keys().next().value);
}

function responseError(status, headers, detail) {
  stats.errors++;
  const retryable = status === 429 || (status >= 500 && status < 600);
  const retryDelay = Math.max(retryAfterMs(headers.get('retry-after')), status === 429 ? RATE_COOLDOWN_MS : 30000);
  if (retryable) gate.defer(retryDelay);
  const message = {
    429: '访问过于频繁，已触发平台限流，请稍等片刻',
    503: 'GD 服务器繁忙（503），请稍后重试',
    521: 'GD 服务器过载（521），请稍后重试',
  }[status] || detail || `接口返回异常（HTTP ${status}）`;
  return Object.assign(new Error(message), { status, retryable, retryAfterMs: retryDelay });
}

async function request(params, ttl, options = {}) {
  const source = String(params.source).replace(/_album$/, '');
  // 下载和网页歌单沿用原通道。公共 API 不依赖网页初始化，也不读取网页缓存。
  const usePublic = publicSources.has(source) && !options.background && params.types !== 'playlist';
  let transport = null;
  if (!options.catalog && !usePublic && websiteSources.has(source)) {
    if (websiteRequester) transport = websiteRequester;
    else if (!publicSources.has(source)) throw Error('官网音源接口尚未初始化，请重启应用后重试');
  }
  const query = buildQuery(params);
  const key = options.catalog ? 'catalog:' + query : transport ? 'website:' + query :
    directSources.has(params.source) && params.types === 'search' ? 'direct-v2:' + query : query;

  // 刷新仍合并正在解析的同一请求；清除磁盘副本，避免失败后又读回旧签名。
  if (inflight.has(key)) return inflight.get(key);
  if (options.refresh) {
    mem.delete(key);
    const file = cacheFile(key);
    if (file) { try { fs.unlinkSync(file); } catch {} }
  }
  const hit = mem.get(key);
  if (!options.refresh && hit && hit.exp > Date.now() && cacheable(params, hit.value)) {
    stats.cacheHits++;
    return hit.value;
  }
  const disk = options.refresh ? null : readDisk(key);
  if (disk !== null && cacheable(params, disk.value)) {
    stats.cacheHits++;
    mem.set(key, disk);
    return disk.value;
  }
  const task = (async () => {
    if (options.catalog || directSources.has(params.source)) {
      const data = options.catalog ? await catalog.search(params) : await direct.request(params);
      if (cacheable(params, data)) remember(key, ttl, data);
      return data;
    }
    function checkWebsite() {
      if (!transport) return;
      checkWebsiteSession?.();
      if (Date.now() < websiteUnavailableUntil) {
        throw Object.assign(Error('GD 网页暂不可用'), { retryable: true, retryAfterMs: websiteUnavailableUntil - Date.now() });
      }
    }
    checkWebsite();
    // 搜索、歌词、封面可能同时排队。首个请求发现网页不可用后，其他前台请求立即换源。
    const priority = options.priority ?? ({ url: 0, lyric: 2, pic: 3 }[params.types] ?? 1);
    await gate.acquire({ ...options, priority, onWait(ms) {
      checkWebsite();
      if (!options.background) {
        if (ms > 7000 && options.interactive) {
          throw Object.assign(Error('GD 正在限流，请稍后重试'), { status: 429, retryAfterMs: ms });
        }
      }
      options.onWait?.(ms);
    } });
    checkWebsite();
    stats.requests++;
    const url = `${BASE}?${query}`;
    let res;
    try {
      res = transport ? await transport(params) : await fetch(url, {
        headers: {
          'User-Agent': UA,
          Accept: 'application/json, text/plain, */*',
          Referer: SITE + '/',
        },
        signal: AbortSignal.timeout(20000),
      });
    } catch (err) {
      stats.errors++;
      if (err.code === 'GD_VERIFICATION_REQUIRED') throw err;
      if (err.code === 'GD_UNAVAILABLE') {
        websiteUnavailableUntil = Date.now() + 60000;
        throw Object.assign(err, { retryable: true, retryAfterMs: 60000 });
      }
      throw Object.assign(new Error('网络连接失败，请检查网络或稍后重试'), { retryable: true });
    }
    if (!res.ok) throw responseError(res.status, res.headers);
    const text = await res.text();
    let data;
    try {
      data = JSON.parse(text);
    } catch {
      stats.errors++;
      throw new Error('接口返回内容无法解析');
    }
    if (data && data.code && Number(data.code) !== 200) {
      throw responseError(Number(data.code), res.headers, data.msg || data.message || `接口错误（code ${data.code}）`);
    }
    if (transport && typeof data?.url === 'string' && data.url) {
      try { data.url = new URL(data.url, WEBSITE).href; } catch { /* 无效链接交给业务接口处理 */ }
    }
    if (cacheable(params, data)) remember(key, ttl, data);
    return data;
  })();

  inflight.set(key, task);
  try {
    return await task;
  } finally {
    inflight.delete(key);
  }
}

/* ------------------------------ 业务接口 ------------------------------ */

function normalizeTrack(item, source) {
  if (!item || !String(item.id ?? '').trim() || !String(item.name ?? '').trim()) return null;
  const access = item.access || (Number(item.vip) === 1 || Number(item.isVip) === 1 ? 'VIP' : '') ||
    (source === 'netease' && ({ 1: 'VIP', 4: '付费' })[Number(item.fee)]);
  const artist = Array.isArray(item.artist)
    ? item.artist.filter(Boolean)
    : String(item.artist || '')
        .split(/[\/、,&]/)
        .map((s) => s.trim())
        .filter(Boolean);
  return {
    id: String(item.id),
    url_id: String(item.url_id || item.id),
    name: String(item.name || '未知曲目'),
    artist,
    album: String(item.album || ''),
    pic_id: item.pic_id ? String(item.pic_id) : '',
    lyric_id: item.lyric_id ? String(item.lyric_id) : '',
    source: String(item.source || source || ''),
    ...(access ? { access: String(access) } : {}),
    ...(item.catalog ? { catalog: String(item.catalog) } : {}),
  };
}

async function search({ source = 'netease', name, count = 20, pages = 1, album = false, purpose }) {
  if (!name || !String(name).trim()) throw new Error('请输入搜索关键词');
  if (album && directSources.has(source)) throw new Error('该音源仅支持歌曲搜索');
  const websiteAlbum = album && !publicSources.has(source);
  const src = album && !websiteAlbum ? `${source}_album` : source;
  const params = { types: websiteAlbum ? 'search_album' : 'search', source: src, name: String(name).trim(), count, pages };
  const first = !album && Number(pages) === 1;
  const normalize = data => {
    if (!Array.isArray(data)) throw Error(String(data?.error || '搜索没有返回结果'));
    const unique = new Map();
    for (const item of data) {
      const track = normalizeTrack(item, source);
      if (track && album && track.source === src) track.source = source;
      if (track && (!unique.has(track.id) || (unique.get(track.id).access && !track.access))) unique.set(track.id, track);
    }
    return [...unique.values()];
  };
  let failure;
  try {
    const result = normalize(await request(params, album ? TTL.album : TTL.search, {
      priority: purpose === 'play' ? 0 : purpose === 'recommend' ? 4 : 1,
      onWait(ms) {
        if (first && ms > 7000) throw Object.assign(Error('GD 正在限流，请稍后重试'), { status: 429, retryAfterMs: ms });
      },
    }));
    if (result.length || !first) return result;
  } catch (err) {
    if (!first || !catalog.supports(source)) throw err;
    failure = err;
  }
  if (!catalog.supports(source)) return [];
  try {
    return normalize(await request(params, 15 * 60000, { catalog: true }));
  } catch (err) {
    // 两个目录都失败时仍须向音源管理报告原请求的限流状态和等待时间。
    const reason = failure || err;
    throw Object.assign(Error((failure?.message || 'GD 没有结果') + '，备用目录查询失败', { cause: err }), {
      status: reason?.status, retryAfterMs: reason?.retryAfterMs, code: reason?.code,
    });
  }
}

async function trackUrl({ source = 'netease', id, url_id, br = '320', access }, options = {}) {
  if (access) throw Error('该歌曲有播放限制，请前往原平台查看权限');
  const preferTrackId = publicSources.has(source) && !options.background;
  const primary = preferTrackId ? id || url_id : url_id || id;
  const alternate = preferTrackId ? url_id : id;
  const params = { types: 'url', source, id: primary, br };
  let data = await request(params, TTL.url, options);
  // 兼容旧收藏的双 ID。只在空结果时回退，限流或服务器错误不重复请求。
  if (!cacheable(params, data) && alternate && String(alternate) !== String(primary)) {
    data = await request({ ...params, id: alternate }, TTL.url, options);
  }
  if (!cacheable(params, data)) throw Object.assign(new Error('未能获取该歌曲的音频地址，请稍后重试'), { trackOnly: true });
  return { url: data.url, br: Number(data.br) || Number(br), actualBr: Number(data.br) || null, size: Number(data.size) || 0 };
}

async function pic({ source = 'netease', id, size = '500', purpose }) {
  if (!id) return { url: '' };
  const data = await request({ types: 'pic', source, id, size }, TTL.pic, { priority: purpose === 'recommend' ? 4 : 3 });
  return { url: (data && data.url) || '' };
}

async function lyric({ source = 'netease', id }) {
  const data = await request({ types: 'lyric', source, id }, TTL.lyric);
  return {
    lyric: (data && data.lyric) || '',
    tlyric: (data && data.tlyric) || '',
  };
}

/* ------------------------------ 在线歌单导入 ------------------------------ */

/** types=playlist 返回的是平台原生结构（网易：ar/al），单独做归一化 */
function normalizePlaylistTrack(t, source) {
  if (!t || !t.id || !t.name) return null;
  const al = t.al || {};
  return {
    id: String(t.id),
    name: String(t.name),
    artist: (t.ar || []).map((a) => a && a.name).filter(Boolean),
    album: al.name || '',
    pic_id: al.pic_str || (al.pic ? String(al.pic) : ''),
    lyric_id: '',
    source,
  };
}

async function playlist({ source = 'netease', id }) {
  const clean = String(id || '').trim();
  if (!/^\d+$/.test(clean)) throw new Error('歌单 ID 无效');
  const data = await request({ types: 'playlist', source, id: clean }, TTL.search);
  const p = data && data.playlist;
  if (!p || !Array.isArray(p.tracks)) throw new Error('歌单不存在或暂不可访问');
  const tracks = p.tracks.map((t) => normalizePlaylistTrack(t, source)).filter(Boolean);
  if (!tracks.length) throw new Error('这个歌单是空的');
  return { name: p.name || '', cover: p.coverImgUrl || '', tracks };
}

/** 供 UI 展示的配额信息 */
function quota() {
  const now = Date.now();
  const used = gate.stamps.filter((t) => now - t < 60000).length;
  return { used, max: 10, windowMinutes: 1, stats: { ...stats } };
}

module.exports = { initCache, setWebsiteRequester, websiteVerified, search, trackUrl, pic, lyric, quota, playlist };
