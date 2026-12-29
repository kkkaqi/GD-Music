'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { AUDIO_EXTENSIONS } = require('./audio-format');

function clean(value, length) {
  const text = String(value || '').replace(/[\\/:*?"<>|\x00-\x1f]/g, ' ').replace(/\s+/g, ' ').trim();
  return Array.from(text).slice(0, length).join('').replace(/[ .]+$/, '');
}

function audioName(track) {
  const artists = Array.isArray(track.artist) ? track.artist : String(track.artist || '').split('/');
  const title = clean(track.name, 62) || '未知歌曲';
  const artist = clean(artists.filter(Boolean).join('、'), 38);
  const base = artist ? title + ' - ' + artist : title;
  return /^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\.|$)/i.test(base) ? '_' + base : base;
}

// 只在存在同名文件时附加序号。先建立新路径，再原子更新索引，最后由调用方移除旧路径。
function publishAudio(dir, original, meta, track, indexPath) {
  fs.mkdirSync(dir, { recursive: true });
  const base = audioName(track);
  let filename, target, created = false;
  for (let n = 1; ; n++) {
    filename = base + (n === 1 ? '' : ' (' + n + ')') + '.' + meta.ext;
    target = path.join(dir, filename);
    try {
      fs.linkSync(original, target);
      created = true;
      break;
    } catch (error) {
      if (error.code === 'EEXIST') {
        const a = fs.statSync(original, { bigint: true });
        const b = fs.lstatSync(target, { bigint: true });
        if (a.ino && a.ino === b.ino && a.dev === b.dev) break;
        continue;
      }
      if (!['ENOTSUP', 'EPERM', 'EXDEV', 'ENOSYS'].includes(error.code)) throw error;
      fs.copyFileSync(original, target, fs.constants.COPYFILE_EXCL);
      created = true;
      break;
    }
  }
  try {
    fs.writeFileSync(indexPath + '.part', JSON.stringify({ ...meta, artist: track.artist, filename }));
    fs.renameSync(indexPath + '.part', indexPath);
  } catch (error) {
    if (created) fs.unlinkSync(target);
    throw error;
  }
  return target;
}

// 旧版已整理过的音频可能仍有两个文件名。大小相同不足以认定为同一个文件。
function retireLegacyPath(original, target, size, justPublished = false) {
  if (original === target) return;
  const a = fs.lstatSync(original, { bigint: true, throwIfNoEntry: false });
  if (!a?.isFile() || a.size !== BigInt(size)) return;
  const b = fs.lstatSync(target, { bigint: true });
  if (!b.isFile() || b.size !== a.size) return;
  if (justPublished || (a.ino && a.ino === b.ino && a.dev === b.dev && a.nlink > 1n)) {
    fs.unlinkSync(original);
  }
}

function isAudioName(name, ext) {
  return typeof name === 'string' && !/[\\/:]/.test(name) && name.endsWith('.' + ext);
}

// 只按本应用的索引删除，绝不按歌名匹配。旧缓存可能同时有哈希文件和可读文件名。
function removeAudio(dir, musicDir, key, track, folderFor) {
  const index = path.join(dir, key + '.json');
  if (!fs.existsSync(index)) return;
  const meta = JSON.parse(fs.readFileSync(index, 'utf8'));
  if (meta.folderId) musicDir = folderFor(meta.folderId);
  if ((meta.source || 'netease') !== (track.source || 'netease') || String(meta.id) !== String(track.id)
      || !AUDIO_EXTENSIONS.has(meta.ext) || !(meta.size > 0)) throw Error('音频索引不匹配');
  const files = [path.join(dir, key + '.' + meta.ext)];
  // 旧版可能把实际为 FLAC 的音频存为 .mp3，整理后索引已纠正扩展名。
  if (meta.ext === 'flac') files.push(path.join(dir, key + '.mp3'));
  if (meta.filename) {
    if (!isAudioName(meta.filename, meta.ext) || (fs.existsSync(musicDir) && fs.lstatSync(musicDir).isSymbolicLink()))
      throw Error('音频路径无效');
    files.push(path.join(musicDir, meta.filename));
  }
  for (const file of files) {
    if (!fs.existsSync(file)) continue;
    const stat = fs.lstatSync(file);
    if (!stat.isFile() || stat.size !== meta.size) throw Error('本地音频已被替换');
    fs.unlinkSync(file);
  }
  fs.unlinkSync(index);
}

module.exports = { audioName, publishAudio, retireLegacyPath, isAudioName, removeAudio };
