'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { writeJson } = require('./snapshots');
const online = new Set([...require('../shared/music-sources.json').map(s => s.value), 'kuwo', 'tencent']);
const LIMIT = 16 * 1024 * 1024;

function clean(str) {
  return String(str || '').normalize('NFKC').toLowerCase().trim().replace(/\s+/g, ' ');
}
function recording(track) {
  const artists = (track.artist || []).map(clean).filter(Boolean).sort();
  return artists.length && clean(track.name) ? JSON.stringify([clean(track.name), artists]) : '';
}
const identity = t => t.source + ':' + t.id;
function duplicates(list) {
  const groups = new Map();
  for (const track of list) {
    const key = recording(track) || identity(track);
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(track);
  }
  return [...groups.values()].filter(group => group.length > 1);
}

function text(value, required = false) {
  if (value == null && !required) return '';
  if (typeof value !== 'string' || (required && !value.trim()) || value.length > 4096)
    throw Error('同步文件中的文字字段无效');
  return value.trim();
}
const identifier = value => Number.isSafeInteger(value) ? String(value) : value;
function row(track) {
  if (!online.has(track?.source) || !Array.isArray(track.artist) || track.artist.length > 100)
    throw Error('同步文件包含无效音源或歌手');
  const id = text(identifier(track.id), true);
  const token = value => /^(?:https?|file|content|app):/i.test(value) ? '' : text(identifier(value));
  return {
    source: track.source, id, name: text(track.name, true), artist: track.artist.map(s => text(s)).filter(Boolean),
    album: text(track.album), url_id: token(track.url_id) || id, lyric_id: token(track.lyric_id) || id,
    pic_id: token(track.pic_id), access: text(track.access), catalog: text(track.catalog),
  };
}

function portable(state, importing = false) {
  if (importing && (state?.app !== 'gd-music' || state.type !== 'library' || state.version !== 1))
    throw Error('请选择 GD Music 的跨端同步文件');
  if (!Array.isArray(state.playlists) || state.playlists.length > 1000) throw Error('歌单列表无效');
  let count = 0;
  function tracks(list) {
    if (!Array.isArray(list) || (count += list.length) > 50000) throw Error('曲目列表过大或格式无效');
    return (importing ? list : list.filter(t => online.has(t.source))).map(row);
  }
  const result = { app: 'gd-music', type: 'library', version: 1, favorites: tracks(state.favorites),
    playlists: state.playlists.map(p => ({ id: text(identifier(p.id), true), name: text(p.name, true), tracks: tracks(p.tracks) })) };
  if (Buffer.byteLength(JSON.stringify(result)) > LIMIT) throw Error('同步文件超过 16 MB');
  return result;
}

function merge(current, incoming) {
  const data = portable(incoming, true);
  let added = 0;
  function union(base, extras) {
    const merged = [...base];
    const indices = new Map(base.map((track, i) => [identity(track), i]));
    const recordings = new Set(base.filter(t => t.source !== 'local').map(recording).filter(Boolean));
    for (const track of extras) {
      const key = identity(track), version = recording(track);
      if (indices.has(key)) {
        const i = indices.get(key);
        if (!merged[i].album && track.album) merged[i] = { ...merged[i], album: track.album };
        continue;
      }
      if (version && recordings.has(version)) continue;
      indices.set(key, merged.length);
      if (version) recordings.add(version);
      merged.push(track);
      added++;
    }
    return merged;
  }
  const favorites = union(current.favorites, data.favorites);
  const lists = new Map(current.playlists.map(p => [identifier(p.id), { ...p }]));
  for (const p of data.playlists) {
    const item = lists.get(p.id) || { ...p, tracks: [] };
    item.tracks = union(item.tracks, p.tracks);
    lists.set(p.id, item);
  }
  return { favorites, playlists: [...lists.values()], added, newLists: lists.size - current.playlists.length,
    newFavorites: favorites.length - current.favorites.length };
}

async function readDocument(file) {
  const stat = await fs.lstat(file);
  if (!stat.isFile() || stat.size > LIMIT || path.extname(file).toLowerCase() !== '.json')
    throw Error('请选择不超过 16 MB 的 JSON 文件');
  return fs.readFile(file, 'utf8');
}

class SyncFile {
  async preview(file, current) {
    const raw = await readDocument(file);
    const incoming = JSON.parse(raw.replace(/^\uFEFF/, ''));
    const { added, newLists, newFavorites } = merge(current, incoming);
    const id = randomUUID();
    this.draft = { id, file, raw, incoming, original: JSON.stringify([current.favorites, current.playlists]) };
    return { id, name: path.basename(file), added, newLists, newFavorites };
  }

  async commit(id, currentLibrary, writeBack = true) {
    const draft = this.draft;
    if (!draft || id !== draft.id) throw Error('请重新选择同步文件');
    this.draft = null;
    const raw = await readDocument(draft.file);
    const current = typeof currentLibrary === 'function' ? currentLibrary() : currentLibrary;
    if (draft.raw !== raw || draft.original !== JSON.stringify([current.favorites, current.playlists]))
      throw Error('歌单或文件已被修改，请重新同步');
    const { favorites, playlists } = merge(current, draft.incoming);
    if (writeBack) writeJson(draft.file, portable({ favorites, playlists }));
    return { favorites, playlists };
  }
}

module.exports = { portable, merge, duplicates, SyncFile };
