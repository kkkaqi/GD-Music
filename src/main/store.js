'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { Snapshots, writeJson } = require('./snapshots');

/** 极简 JSON 状态存储：原子写入 + 去抖动，避免频繁落盘 */

const DEFAULTS = require('../shared/state-defaults.json');
const qualityCodes = new Set(require('../shared/qualities.json').map(q => q.value));

let file = null;
let timer = null;
let pending = null;
let writable = false;
let backups;
let lastSnapshot;
let current;
let message = '';

function init(dir) {
  close();
  file = path.join(dir, 'state.json');
  pending = null;
  writable = false;
  current = null;
  lastSnapshot = '';
  message = '';
  backups = new Snapshots(dir, validate);
}

function validate(raw) {
  const id = value => (typeof value === 'string' && value.trim() !== '') || Number.isSafeInteger(value);
  const song = t => t && id(t.id) && typeof t.name === 'string' &&
    (t.artist == null || (Array.isArray(t.artist) && t.artist.every(a => typeof a === 'string')));
  // 旧版允许省略歌手。只补齐缺失字段，不能跳过损坏的曲目再把残缺的列表保存回去。
  const withArtist = t => t.artist == null ? { ...t, artist: [] } : t;
  function tracks(list) {
    if (!Array.isArray(list)) throw Error('本地曲目列表异常');
    let normalized = list;
    for (let i = 0; i < list.length; i++) {
      if (!song(list[i])) throw Error('本地曲目结构异常');
      if (list[i].artist == null) {
        if (normalized === list) normalized = list.slice();
        normalized[i] = withArtist(list[i]);
      }
    }
    return normalized;
  }
  if (!raw || typeof raw !== 'object' || Array.isArray(raw) || !Object.keys(DEFAULTS).some(k => k in raw)) {
    throw Error('本地数据结构异常');
  }
  const data = { ...structuredClone(DEFAULTS), ...raw };
  for (const key of ['favorites', 'recent', 'queue']) data[key] = tracks(data[key]);
  if (!Array.isArray(data.playlists)) throw Error('本地歌单列表异常');
  data.playlists = data.playlists.map(p => {
    if (!p || !id(p.id) || typeof p.name !== 'string') throw Error('本地歌单结构异常');
    return { ...p, tracks: tracks(p.tracks) };
  });
  const quality = Number.isSafeInteger(data.quality) ? String(data.quality) : data.quality;
  data.quality = qualityCodes.has(quality) ? quality : DEFAULTS.quality;
  for (const key of ['autoDownloadHighest', 'deleteOnUnlike', 'showTranslation', 'autoUpdate', 'gapless']) {
    if (typeof data[key] !== 'boolean') data[key] = DEFAULTS[key];
  }
  if (!Number.isFinite(data.volume) || data.volume < 0 || data.volume > 1) data.volume = DEFAULTS.volume;
  if (!Number.isSafeInteger(data.queueIndex) || data.queueIndex < 0) data.queueIndex = 0;
  if (!Number.isFinite(data.lastTime) || data.lastTime < 0) data.lastTime = 0;
  if (!['order', 'single', 'shuffle'].includes(data.mode)) data.mode = DEFAULTS.mode;
  data.lastTrack = song(data.lastTrack) ? withArtist(data.lastTrack) : null;
  return data;
}

function load() {
  writable = false;
  message = '';
  try {
    current = validate(JSON.parse(fs.readFileSync(file, 'utf8')));
  } catch (error) {
    const missing = error.code === 'ENOENT';
    if (error.code && !missing) throw Error('无法读取本地数据，原文件已保留', { cause: error });
    const ids = backups.ids();
    if (!ids.length && missing) current = structuredClone(DEFAULTS);
    else {
      const latest = backups.list()[0];
      if (!latest) throw Error('无法读取本地数据，原文件已保留', { cause: error });
      if (!missing) fs.copyFileSync(file, path.join(path.dirname(file), 'state.damaged-' + Date.now() + '.json'), fs.constants.COPYFILE_EXCL);
      current = backups.read(latest.id);
      writeJson(file, current);
      message = '本地数据异常，已从最近有效备份恢复。';
    }
  }
  lastSnapshot = '';
  writable = true;
  return structuredClone(current);
}

function fingerprint(data) {
  const { queue, queueIndex, recent, lastTime, lastTrack, ...library } = data;
  return JSON.stringify(library);
}

function flush(strict = false) {
  if (!pending || !file || !writable) return;
  const data = pending;
  try {
    fs.mkdirSync(path.dirname(file), { recursive: true });
    const signature = fingerprint(data);
    // 首次落盘再读取最近一次快照，避免拖慢首屏或在每次启动时挤掉历史版本。
    if (!lastSnapshot) {
      const latest = backups.ids()[0];
      if (latest) {
        try { lastSnapshot = fingerprint(backups.read(latest)); }
        catch (error) { console.warn('最近的备份不可读，将保存新备份', error.code || error.name); }
      }
      const original = fingerprint(current);
      if (original !== lastSnapshot && original !== signature && (current.favorites.length || current.playlists.length)) {
        backups.save(current);
        lastSnapshot = original;
      }
    }
    writeJson(file, data);
    current = data;
    pending = null;
    if (signature !== lastSnapshot) {
      const snapshot = backups.save(data);
      lastSnapshot = signature;
      return snapshot;
    }
  } catch (err) {
    console.error('[store] 写入失败', err.message);
    if (strict) throw err;
  }
}

function save(state) {
  if (!writable) throw Error('本地数据尚未成功读取，已暂停保存');
  pending = validate(state);
  if (timer) clearTimeout(timer);
  timer = setTimeout(flush, 400);
}

function close() {
  if (timer) clearTimeout(timer);
  timer = null;
  flush();
}

function backup() {
  if (!writable) throw Error('本地数据只读，无法创建新备份');
  const saved = flush(true) || backups.save(current);
  lastSnapshot = fingerprint(current);
  return saved;
}

function restore(id) {
  const recovered = backups.read(id);
  if (writable) backup();
  else if (fs.existsSync(file)) {
    fs.copyFileSync(file, path.join(path.dirname(file), 'state.damaged-' + Date.now() + '.json'), fs.constants.COPYFILE_EXCL);
  }
  writeJson(file, recovered);
  pending = null;
  current = recovered;
  writable = true;
  message = '';
  // 撤销用的快照不能成为重启自动恢复的目标。主文件已发布时即使补存快照失败，
  // 也必须把新状态返回给渲染进程，避免旧界面在退出时覆盖恢复结果。
  try {
    backups.save(current);
    lastSnapshot = fingerprint(current);
  } catch (error) {
    lastSnapshot = '';
    message = '已恢复本机资料，但创建最新备份失败，请检查可用空间和目录权限。';
    console.warn('[store] 恢复后补存备份失败', error.code || error.name);
  }
  return structuredClone(current);
}

module.exports = { init, load, save, close, backup, restore, commit: () => flush(true),
  notice: () => message, listBackups: () => backups.list(), DEFAULTS };
