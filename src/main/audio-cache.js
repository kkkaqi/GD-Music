'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { Readable, Transform } = require('node:stream');
const { pipeline } = require('node:stream/promises');
const { setImmediate: yieldToUI } = require('node:timers/promises');
const { retryAfterMs } = require('./request-gate');
const { audioExtension, AUDIO_EXTENSIONS } = require('./audio-format');
const { publishAudio, retireLegacyPath, isAudioName, removeAudio } = require('./audio-files');
const MAX_AUTO_RETRIES = 3;
const qualities = require('../shared/qualities.json');
const musicSources = require('../shared/music-sources.json');
const canDownload = source => musicSources.find(s => s.value === source)?.download !== false;

// 完整文件才发布；按音源、歌曲、请求音质隔离，重启后无需在线解析地址。
class AudioCache {
  constructor(dir, resolver, fetcher = fetch) {
    this.dir = dir;
    this.musicDir = path.join(dir, '音乐');
    this.resolver = resolver;
    this.fetcher = fetcher;
    this.inflight = new Map();
    this.wanted = new Map();
    this.failures = new Map();
    this.refreshWanted = new Set();
    this.worker = null;
    this.active = '';
    this.now = Date.now;
    this.sleep = ms => new Promise(r => setTimeout(r, ms));
    this.retries = new Map();
    this.nextAttemptAt = 0;
    this.pauseUntil = 0;
    this.waitUntil = 0;
    this.waitReason = '';
    this.streamOnly = 0;
    this.inactivityTimeoutMs = 120000;
  }
  key(p) {
    return crypto.createHash('sha256').update(JSON.stringify([p.source || 'netease', String(p.id), String(p.br || '320')])).digest('hex');
  }
  read(key) {
    try {
      const meta = JSON.parse(fs.readFileSync(path.join(this.dir, key + '.json'), 'utf8'));
      const ext = AUDIO_EXTENSIONS.has(meta.ext) ? meta.ext : 'audio';
      const named = isAudioName(meta.filename, ext);
      if (!(meta.size > 0)) return null;
      const candidates = [];
      if (named) candidates.push(path.join(this.musicDir, meta.filename));
      candidates.push(path.join(this.dir, key + '.' + ext));
      // 早期迁移只修正了索引的格式，哈希路径上仍可能是 .mp3。
      if (ext === 'flac') candidates.push(path.join(this.dir, key + '.mp3'));
      const file = candidates.find(candidate => {
        const stat = fs.lstatSync(candidate, { throwIfNoEntry: false });
        return stat?.isFile() && stat.size === meta.size;
      });
      if (!file) return null;
      // 兼容之前被服务器错误 MIME 标成 MP3 的无损缓存，无需重新下载。
      if (file.endsWith('.mp3') && (ext === 'flac' || Number(meta.br) > 320)) {
        const prefix = Buffer.alloc(4);
        const fd = fs.openSync(file, 'r');
        try { fs.readSync(fd, prefix, 0, 4, 0); } finally { fs.closeSync(fd); }
        if (prefix.toString('ascii') === 'fLaC') {
          meta.ext = 'flac'; meta.type = 'audio/flac';
        } else if (ext === 'flac') return null;
      }
      return { ...meta, file, url: `app://bundle/audio-cache/${key}`, cached: true };
    } catch { return null; }
  }
  lookup(p) { return this.read(this.key(p)); }
  async organize(state) {
    const entries = await fs.promises.readdir(this.dir).catch(err => {
      if (err.code === 'ENOENT') return [];
      throw err;
    });
    const legacy = new Map();
    for (const file of entries) {
      const match = /^([a-f0-9]{64})\.([a-z0-9]+)$/.exec(file);
      if (!match || !AUDIO_EXTENSIONS.has(match[2])) continue;
      if (!legacy.has(match[1])) legacy.set(match[1], []);
      legacy.get(match[1]).push(file);
    }
    if (!legacy.size) return;
    if (fs.lstatSync(this.musicDir, { throwIfNoEntry: false })?.isSymbolicLink()) return;
    const artists = new Map();
    const collect = tracks => {
      if (!Array.isArray(tracks)) return;
      for (const t of tracks) {
        if (t?.artist?.length) artists.set(t.source + ':' + t.id, t.artist);
      }
    };
    for (const list of state.playlists || []) collect(list?.tracks);
    collect(state.recent);
    collect(state.queue);
    collect(state.favorites);
    for (const [key, files] of legacy) {
      await yieldToUI();
      const cached = this.read(key);
      if (!cached || !cached.name || !AUDIO_EXTENSIONS.has(cached.ext)) continue;
      const { file, url, cached: ready, ...meta } = cached;
      const artist = meta.artist || artists.get(meta.source + ':' + meta.id);
      try {
        const move = path.dirname(file) === this.dir;
        const target = move
          ? publishAudio(this.musicDir, file, meta, { name: meta.name, artist }, path.join(this.dir, key + '.json'))
          : file;
        for (const name of files) {
          const original = path.join(this.dir, name);
          retireLegacyPath(original, target, meta.size, move && original === file);
        }
      } catch (error) {
        // 保留旧索引，文件占用或目录暂时只读时仍可离线播放。
        console.warn('整理本地音频失败', error.code);
      }
    }
  }
  async resolve(p) { return this.lookup(p) || this.resolver(p, { refresh: p.refresh === true }); }
  ensure(p) {
    if (p.access) return Promise.reject(Error('该歌曲有下载限制'));
    if (!canDownload(p.source)) return Promise.reject(Error('该音源仅支持在线播放，不提供音频下载'));
    const key = this.key(p);
    const found = this.lookup(p);
    if (found) return Promise.resolve(found);
    if (this.inflight.has(key)) return this.inflight.get(key).task;
    const refresh = this.refreshWanted.delete(key);
    const controller = new AbortController();
    const task = this.download(p, key, controller, refresh).catch(err => {
      if (!controller.signal.aborted && !refresh && [403, 410].includes(err.status))
        return this.download(p, key, controller, true);
      throw err;
    }).catch(err => {
      // pipeline 将中断统一包装为 AbortError，保留原始原因以区分超时重试与主动取消。
      if (controller.signal.aborted) throw controller.signal.reason;
      throw err;
    }).finally(() => this.inflight.delete(key));
    this.inflight.set(key, { task, controller });
    return task;
  }
  async download(p, key, controller, refresh) {
    const meta = await this.resolver(p, { background: true, refresh, onWait: ms => {
      this.waitUntil = ms ? this.now() + ms : 0;
      this.waitReason = ms ? '等待请求额度，稍后自动继续' : '';
    } });
    controller.signal.throwIfAborted();
    if (!meta?.url || !/^https?:\/\//i.test(meta.url)) throw Error('暂无可用音源');
    fs.mkdirSync(this.dir, { recursive: true });
    const tmp = path.join(this.dir, key + '.part');
    const metaFile = path.join(this.dir, key + '.json');
    // 只在持续无数据时超时；大体积无损或较慢连接仍可继续流式下载。
    const timeout = setTimeout(() => controller.abort(Object.assign(
      new DOMException('音频下载长时间没有进度，请稍后重试', 'TimeoutError'), { retryable: true })),
      this.inactivityTimeoutMs);
    try {
      const res = await this.fetcher(meta.url, {
        signal: controller.signal,
        headers: { ...(new URL(meta.url).protocol === 'https:' ? { Referer: 'https://music.gdstudio.org/' } : {}), 'User-Agent': 'Mozilla/5.0',
          Range: 'bytes=0-' },
      }).catch(err => { throw Object.assign(err, { retryable: true }); });
      timeout.refresh();
      const type = (res.headers.get('content-type') || 'application/octet-stream').split(';')[0];
      if (!res.ok || !res.body || /text|json|xml/i.test(type)) {
        await res.body?.cancel().catch(() => {});
        throw Object.assign(Error(`音频下载失败（HTTP ${res.status}）`), {
          status: res.status, retryable: res.status === 429 || res.status >= 500,
          retryAfterMs: Math.max(retryAfterMs(res.headers.get('retry-after'), this.now()), res.status === 429 ? 300000 : 0),
        });
      }
      let expectedSize = Number(res.headers.get('content-length')) || 0;
      if (res.status === 206) {
        const range = /^bytes 0-(\d+)\/(\d+)$/.exec(res.headers.get('content-range') || '');
        if (!range || Number(range[1]) + 1 !== Number(range[2])) {
          await res.body.cancel().catch(() => {});
          throw Object.assign(Error('音频服务器未返回完整文件，请稍后重试'), { retryable: true });
        }
        expectedSize = Number(range[2]);
      }
      let size = 0;
      let prefix = Buffer.alloc(0);
      const limiter = new Transform({ transform(chunk, enc, cb) {
        timeout.refresh();
        if (prefix.length < 4) prefix = Buffer.concat([prefix, chunk.subarray(0, 4 - prefix.length)]);
        size += chunk.length;
        cb(null, chunk);
      } });
      try { await pipeline(Readable.fromWeb(res.body), limiter, fs.createWriteStream(tmp), { signal: controller.signal }); }
      catch (err) {
        if (['ECONNRESET', 'ETIMEDOUT', 'UND_ERR_SOCKET', 'UND_ERR_BODY_TIMEOUT', 'UND_ERR_HEADERS_TIMEOUT'].includes(err.code || err.cause?.code) ||
          ['AbortError', 'TimeoutError'].includes(err.name)) err.retryable = true;
        throw err;
      }
      controller.signal.throwIfAborted();
      if (!size) throw Error('音频文件为空');
      if (expectedSize && size !== expectedSize) throw Object.assign(Error('音频文件下载不完整，请稍后重试'), { retryable: true });
      const ext = audioExtension(meta.url, type, 'audio', prefix);
      publishAudio(this.musicDir, tmp, { size, type: ext === 'flac' ? 'audio/flac' : type,
        ext, name: p.name, br: meta.br || p.br, source: p.source, id: p.id }, p, metaFile);
      return this.lookup(p);
    } finally {
      clearTimeout(timeout);
      for (const partial of [tmp, metaFile + '.part']) {
        try { fs.unlinkSync(partial); } catch {}
      }
    }
  }
  syncFavorites(tracks, br = '320', unliked = null) {
    const valid = (Array.isArray(tracks) ? tracks : []).filter(t => t && t.id != null);
    this.restricted = valid.filter(t => t.access).length;
    this.streamOnly = valid.filter(t => !t.access && !canDownload(t.source)).length;
    this.wanted = new Map(valid.filter(t => !t.access && canDownload(t.source)).map(t => {
      const p = { source: t.source || 'netease', id: String(t.id), url_id: t.url_id, br, name: t.name, artist: t.artist };
      return [this.key(p), p];
    }));
    for (const key of this.refreshWanted) if (!this.wanted.has(key)) this.refreshWanted.delete(key);
    this.start();
    if (unliked?.id == null || valid.some(t => (t.source || 'netease') === (unliked.source || 'netease')
        && String(t.id) === String(unliked.id))) return;
    let failure;
    for (const { value } of qualities) {
      const key = this.key({ ...unliked, br: value });
      this.inflight.get(key)?.controller.abort(Object.assign(Error('已取消喜欢'), { unliked: true }));
      this.failures.delete(key);
      this.retries.delete(key);
      try { removeAudio(this.dir, this.musicDir, key, unliked); }
      catch (err) { failure = err; }
    }
    if (failure) throw failure;
  }
  start() {
    if (this.worker) {
      this.scanRequested = true;
      return;
    }
    this.worker = this.run().finally(() => {
      this.worker = null;
      // 只有扫描结束和清理任务之间又收到更新才需重跑。
      if (this.scanRequested) this.start();
    });
  }
  async run() {
    const ready = new Set();
    for (;;) {
      if (this.scanRequested) ready.clear();
      this.scanRequested = false;
      const jobs = [];
      let checked = 0;
      for (const [key, p] of this.wanted) {
        if (this.failures.has(key) || ready.has(key)) continue;
        if (this.lookup(p)) {
          ready.add(key);
          this.retries.delete(key);
        }
        else jobs.push([key, p]);
        if (++checked % 8 === 0) {
          await yieldToUI();
          if (this.scanRequested) break;
        }
      }
      if (this.scanRequested) continue;
      if (!jobs.length) break;
      const now = this.now();
      const earliest = Math.min(...jobs.map(([key]) => this.retries.get(key)?.nextAt || 0));
      const waitUntil = Math.max(this.nextAttemptAt, this.pauseUntil, earliest);
      if (waitUntil > now) {
        this.waitUntil = waitUntil;
        this.waitReason = this.pauseUntil > now ? '服务器繁忙或限流，等待后自动重试' : '慢速下载排队中';
        await this.sleep(Math.min(waitUntil - now, 1000));
        continue;
      }
      const job = jobs.filter(([key]) => (this.retries.get(key)?.nextAt || 0) <= now)
        .sort(([a], [b]) => (this.retries.get(a)?.attempts || 0) - (this.retries.get(b)?.attempts || 0))[0];
      const [key, p] = job;
      this.active = p.name || p.id;
      this.waitUntil = 0;
      this.waitReason = '';
      this.nextAttemptAt = now + 8000;
      try {
        await this.ensure(p);
        ready.add(key);
        this.retries.delete(key);
      } catch (err) {
        if (err.unliked) {
          this.active = '';
          continue;
        }
        if (err.retryable || err.status === 429 || (err.status >= 500 && err.status < 600)) {
          const attempts = (this.retries.get(key)?.attempts || 0) + 1;
          const delay = Math.max(err.retryAfterMs || 0, Math.min(300000, 30000 * 2 ** Math.min(attempts - 1, 4)));
          this.pauseUntil = this.now() + delay;
          if (attempts > MAX_AUTO_RETRIES) {
            this.retries.delete(key);
            this.failures.set(key, err.message);
          } else {
            this.retries.set(key, { attempts, nextAt: this.pauseUntil, message: err.message });
          }
        } else this.failures.set(key, err.message);
      }
      this.nextAttemptAt = Math.max(this.nextAttemptAt, this.now() + 8000);
      this.active = '';
    }
    this.waitUntil = 0;
    this.waitReason = '';
  }
  async idle() { while (this.worker) await this.worker; }
  retry() {
    for (const key of this.failures.keys()) if (this.wanted.has(key)) this.refreshWanted.add(key);
    this.failures.clear();
    this.start();
  }
  status() {
    let ready = 0, failed = 0, retrying = 0;
    for (const [key, p] of this.wanted) {
      if (this.lookup(p)) ready++;
      else if (this.failures.has(key)) failed++;
      else if (this.retries.has(key)) retrying++;
    }
    return { total: this.wanted.size, ready, failed, retrying, streamOnly: this.streamOnly, restricted: this.restricted || 0, active: this.active, directory: this.musicDir,
      waitSeconds: Math.max(0, Math.ceil((this.waitUntil - this.now()) / 1000)), waitReason: this.waitReason };
  }
  async serve(request) {
    const key = new URL(request.url).pathname.split('/').pop();
    if (!/^[a-f0-9]{64}$/.test(key)) return new Response('Not found', { status: 404 });
    const meta = this.read(key);
    if (!meta) return new Response('Not found', { status: 404 });
    let start = 0, end = meta.size - 1;
    const range = request.headers.get('range');
    if (range) {
      const m = /^bytes=(\d*)-(\d*)$/.exec(range);
      if (!m || (!m[1] && !m[2])) return new Response(null, { status: 416 });
      if (!m[1]) start = Math.max(0, meta.size - Number(m[2]));
      else { start = Number(m[1]); if (m[2]) end = Math.min(Number(m[2]), end); }
      if (start > end || start >= meta.size) return new Response(null, { status: 416, headers: { 'Content-Range': `bytes */${meta.size}` } });
    }
    const headers = { 'Content-Type': meta.type, 'Content-Length': String(end - start + 1), 'Accept-Ranges': 'bytes' };
    if (range) headers['Content-Range'] = `bytes ${start}-${end}/${meta.size}`;
    return new Response(request.method === 'HEAD' ? null : Readable.toWeb(fs.createReadStream(meta.file, { start, end })), { status: range ? 206 : 200, headers });
  }
}
module.exports = { AudioCache };
