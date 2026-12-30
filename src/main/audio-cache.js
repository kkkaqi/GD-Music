'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { Readable, Transform } = require('node:stream');
const { pipeline } = require('node:stream/promises');
const { setImmediate: yieldToUI } = require('node:timers/promises');
const { retryAfterMs } = require('./request-gate');
const { audioExtension, AUDIO_EXTENSIONS } = require('./audio-format');
const { mediaResponse } = require('./media-response');
const { MusicFolders } = require('./music-folders');
const { publishAudio, retireLegacyPath, isAudioName, removeAudio } = require('./audio-files');
const MAX_AUTO_RETRIES = 3;
const { descendingQuality, favoriteQuality } = require('../shared/favorite-quality.mjs');
const musicSources = require('../shared/music-sources.json');
const directSources = new Set(musicSources.filter(s => s.direct).map(s => s.value));
const canDownload = source => source !== 'local' && musicSources.find(s => s.value === source)?.download !== false;

// 完整文件才发布；按音源、歌曲、请求音质隔离，重启后无需在线解析地址。
class AudioCache {
  constructor(dir, resolver, fetcher = fetch, onVerificationRequired) {
    this.dir = dir;
    this.folders = new MusicFolders(dir);
    this.defaultDir = this.folders.defaultDir;
    this.resolver = resolver;
    this.fetcher = fetcher;
    this.onVerificationRequired = onVerificationRequired;
    this.inflight = new Map();
    this.wanted = new Map();
    this.ready = new Set();
    this.selection = null;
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
    this.websitePaused = false;
    this.inactivityTimeoutMs = 120000;
  }
  get musicDir() { return this.folders.current; }
  chooseDirectory(folder) { return this.folders.choose(folder); }
  key(p) {
    return crypto.createHash('sha256').update(JSON.stringify([p.source || 'netease', String(p.id), String(p.br || '320')])).digest('hex');
  }
  read(key, checkStorage = false) {
    try {
      const meta = JSON.parse(fs.readFileSync(path.join(this.dir, key + '.json'), 'utf8'));
      const ext = AUDIO_EXTENSIONS.has(meta.ext) ? meta.ext : 'audio';
      const named = isAudioName(meta.filename, ext);
      if (!(meta.size > 0)) return null;
      const candidates = [];
      if (named) candidates.push(path.join(this.folders.resolve(meta.folderId), meta.filename));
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
    } catch (error) {
      if (checkStorage && error.code === 'MUSIC_FOLDER') throw error;
      return null;
    }
  }
  lookup(p, checkStorage) { return this.read(this.key(p), checkStorage); }
  // 自动下载和离线播放可以复用其他档位。手动另存仍精确匹配用户选择的音质。
  reusable(p, checkStorage = false) {
    const selected = String(p.br || '320');
    const exact = this.lookup(p, checkStorage);
    if (exact) return exact;
    for (const br of descendingQuality) {
      if (br === selected) continue;
      const hit = this.read(this.key({ ...p, br }), checkStorage);
      if (hit) return hit;
    }
    return null;
  }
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
    if (fs.lstatSync(this.defaultDir, { throwIfNoEntry: false })?.isSymbolicLink()) return;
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
          ? publishAudio(this.defaultDir, file, meta, { name: meta.name, artist }, path.join(this.dir, key + '.json'))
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
  async resolve(p) {
    const found = this.reusable(p);
    if (found) return found;
    for (const br of descendingQuality) {
      const key = this.key({ ...p, br });
      if (this.ready.delete(key) && this.wanted.has(key)) {
        this.start();
        break;
      }
    }
    return this.resolver(p, { refresh: p.refresh === true, interactive: true,
      priority: p.purpose === 'preload' ? 4 : 0 });
  }
  ensure(p, favorite = false) {
    if (p.access) return Promise.reject(Error('该歌曲有下载限制'));
    if (!canDownload(p.source)) return Promise.reject(Error('该音源仅支持在线播放，不提供音频下载'));
    const key = this.key(p);
    try {
      const found = favorite ? this.reusable(p, true) : this.lookup(p, true);
      if (found) return Promise.resolve(found);
      this.folders.target();
    } catch (error) { return Promise.reject(error); }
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
    if (!meta?.url || !/^https?:\/\//i.test(meta.url)) throw Object.assign(Error('暂无可用音源'), { trackOnly: true });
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
      }).catch(err => {
        if (err.code === 'GD_VERIFICATION_REQUIRED') throw err;
        throw Object.assign(err, { retryable: true });
      });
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
      publishAudio(this.folders.target(), tmp, { size, folderId: this.folders.selected,
        actualBr: meta.actualBr === undefined ? meta.br : meta.actualBr, type: ext === 'flac' ? 'audio/flac' : type,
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
    const valid = (Array.isArray(tracks) ? tracks : []).filter(t => t && t.id != null && t.source !== 'local');
    if (unliked?.source === 'local') unliked = null;
    const selection = JSON.stringify(valid.map(t => [favoriteQuality(t, br), t.source, t.id, t.url_id, t.name, t.artist, t.access]));
    if (!unliked && this.selection === selection) return;
    this.selection = selection;
    this.restricted = valid.filter(t => t.access).length;
    this.streamOnly = valid.filter(t => !t.access && !canDownload(t.source)).length;
    const previous = this.wanted;
    this.wanted = new Map(valid.filter(t => !t.access && canDownload(t.source)).map(t => {
      const quality = favoriteQuality(t, br);
      const p = { source: t.source || 'netease', id: String(t.id), url_id: t.url_id, name: t.name, artist: t.artist,
        br: quality === 'highest' ? descendingQuality[0] : quality, highest: quality === 'highest' };
      return [this.key(p), p];
    }));
    for (const [key, job] of previous) {
      // 自动与手选 999 共用缓存键，重新收藏时不继承前一次任务的失败或退避。
      if (this.wanted.get(key)?.highest === job.highest) continue;
      this.refreshWanted.delete(key);
      this.ready.delete(key);
      this.failures.delete(key);
      this.retries.delete(key);
    }
    this.start();
    if (unliked?.id == null || valid.some(t => (t.source || 'netease') === (unliked.source || 'netease')
        && String(t.id) === String(unliked.id))) return;
    let failure;
    for (const br of descendingQuality) {
      const key = this.key({ ...unliked, br });
      this.inflight.get(key)?.controller.abort(Object.assign(Error('已取消喜欢'), { unliked: true }));
      this.failures.delete(key);
      this.retries.delete(key);
      try { removeAudio(this.dir, this.defaultDir, key, unliked, id => this.folders.resolve(id)); }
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
  needsFile(key, p) {
    try {
      if (!this.reusable(p, true)) {
        this.folders.target();
        return true;
      }
      this.ready.add(key);
    } catch (error) { this.failures.set(key, error.message); }
    this.retries.delete(key);
    return false;
  }
  async ensureFavorite(key, p) {
    const levels = p.highest && !directSources.has(p.source) ? descendingQuality : [p.br];
    for (const br of levels) {
      if (this.wanted.get(key)?.highest !== p.highest) return;
      try {
        return await this.ensure({ ...p, br }, true);
      } catch (err) {
        // 只对明确无该档音频的结果降级。验证、限流、断网仍交给原队列处理。
        if (!err.trackOnly || err.status || err.retryable || err.code || br === levels.at(-1)) throw err;
      }
    }
  }
  async run() {
    let jobs;
    for (;;) {
      // 排队和退避只查看内存里的任务。轮到该曲时 ensure 会再次检查实际文件。
      if (!jobs || this.scanRequested) {
        this.scanRequested = false;
        jobs = [];
        let checked = 0;
        for (const [key, p] of this.wanted) {
          if (this.failures.has(key) || this.ready.has(key)) continue;
          if (this.needsFile(key, p)) jobs.push([key, p]);
          if (++checked % 8 === 0) {
            await yieldToUI();
            if (this.scanRequested) break;
          }
        }
        if (this.scanRequested) continue;
      }
      if (this.websitePaused) jobs = jobs.filter(([, p]) => directSources.has(p.source));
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
        await this.ensureFavorite(key, p);
        if (this.wanted.get(key)?.highest === p.highest) this.ready.add(key);
        this.retries.delete(key);
      } catch (err) {
        if (err.unliked || this.wanted.get(key)?.highest !== p.highest) {
          this.active = '';
          jobs = jobs.filter(([id]) => id !== key);
          continue;
        }
        if (err.code === 'GD_VERIFICATION_REQUIRED') {
          // 等用户在官网窗口完成验证，保留未完成任务，不占用重试次数。
          this.websitePaused = true;
          this.retries.delete(key);
          this.onVerificationRequired?.();
        } else if (err.retryable || err.status === 429 || (err.status >= 500 && err.status < 600)) {
          const attempts = (this.retries.get(key)?.attempts || 0) + 1;
          const delay = Math.max(err.retryAfterMs || 0, Math.min(300000, 30000 * 2 ** Math.min(attempts - 1, 4)));
          this.pauseUntil = this.now() + delay;
          if (attempts > MAX_AUTO_RETRIES) {
            this.retries.delete(key);
            this.failures.set(key, err.message);
          } else {
            this.retries.set(key, { attempts, nextAt: this.pauseUntil, message: err.message });
          }
        } else {
          this.retries.delete(key);
          this.failures.set(key, err.message);
        }
      }
      if (!this.retries.has(key)) jobs = jobs.filter(([id]) => id !== key);
      this.nextAttemptAt = Math.max(this.nextAttemptAt, this.now() + 8000);
      this.active = '';
    }
    this.waitUntil = 0;
    this.waitReason = '';
  }
  async idle() { while (this.worker) await this.worker; }
  resumeAfterVerification() {
    if (!this.websitePaused) return;
    this.websitePaused = false;
    this.start();
  }
  retry() {
    this.ready.clear();
    for (const key of this.failures.keys()) if (this.wanted.has(key)) this.refreshWanted.add(key);
    this.failures.clear();
    this.start();
  }
  status() {
    let ready = 0, failed = 0, retrying = 0, waitingVerification = 0;
    let directoryError = this.folders.error;
    for (const [key, track] of this.wanted) {
      if (this.ready.has(key)) ready++;
      else if (this.failures.has(key)) {
        failed++;
        if (this.failures.get(key)?.includes('目录')) directoryError = this.failures.get(key);
      }
      else if (this.websitePaused && !directSources.has(track.source)) waitingVerification++;
      else if (this.retries.has(key)) retrying++;
    }
    return { total: this.wanted.size, ready, failed, retrying, waitingVerification, directoryError, streamOnly: this.streamOnly, restricted: this.restricted || 0, active: this.active, directory: this.musicDir,
      waitSeconds: Math.max(0, Math.ceil((this.waitUntil - this.now()) / 1000)), waitReason: this.waitReason };
  }
  async serve(request) {
    const key = new URL(request.url).pathname.split('/').pop();
    if (!/^[a-f0-9]{64}$/.test(key)) return new Response('Not found', { status: 404 });
    const meta = this.read(key);
    if (!meta) return new Response('Not found', { status: 404 });
    return mediaResponse(request, meta);
  }
}
module.exports = { AudioCache };
