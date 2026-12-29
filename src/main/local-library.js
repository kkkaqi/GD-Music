'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { createHash } = require('node:crypto');
const { mediaResponse } = require('./media-response');
const { writeJson } = require('./snapshots');

const TYPES = { mp3: 'audio/mpeg', flac: 'audio/flac', m4a: 'audio/mp4', wav: 'audio/wav', opus: 'audio/ogg',
  ogg: 'audio/ogg', webm: 'audio/webm', aac: 'audio/aac' };
const extension = file => path.extname(file).slice(1).toLowerCase();
const hashPath = file => createHash('sha256').update(process.platform === 'win32' ? file.toLowerCase() : file).digest('hex');

function describe(file, id) {
  const base = path.basename(file, path.extname(file));
  const split = base.lastIndexOf(' - ');
  const name = split > 0 ? base.slice(0, split).trim() : base;
  const artist = split > 0 ? base.slice(split + 3).split(/、|，/).map(s => s.trim()).filter(Boolean) : [];
  return { id, name, artist, album: '', source: 'local' };
}

class LocalLibrary {
  constructor(dir) {
    this.indexFile = path.join(dir, 'local-library.json');
    this.files = null;
  }

  load() {
    if (this.files) return this.files;
    try {
      const files = JSON.parse(fs.readFileSync(this.indexFile, 'utf8'));
      if (!Array.isArray(files)) throw Error('本地音乐索引异常');
      this.files = new Map(files.filter(file => typeof file === 'string' && path.isAbsolute(file)
        && Object.hasOwn(TYPES, extension(file))).map(file => [hashPath(file), file]));
    } catch (error) {
      if (error.code !== 'ENOENT') throw Error('本地音乐索引读取失败，原文件已保留');
      this.files = new Map();
    }
    return this.files;
  }

  list() {
    return Array.from(this.load(), ([id, file]) => describe(file, id))
      .sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'));
  }

  async scan(root) {
    if (this.scanning) throw Error('已有扫描任务正在进行');
    this.scanning = true;
    try {
      const files = new Map(this.load());
      const before = files.size;
      const todo = [await fs.promises.realpath(root)];
      let skipped = 0, visited = 0;
      while (todo.length) {
        const folder = todo.pop();
        if (++visited > 10000) throw Error('目录数量过多，请选择更小的目录');
        let stream;
        try { stream = await fs.promises.opendir(folder); }
        catch (error) { if (visited === 1) throw error; skipped++; continue; }
        for await (const entry of stream) {
          const file = path.join(folder, entry.name);
          if (entry.isSymbolicLink()) continue;
          if (entry.isDirectory()) { todo.push(file); continue; }
          if (!entry.isFile() || !Object.hasOwn(TYPES, extension(file))) continue;
          const stat = await fs.promises.lstat(file).catch(() => null);
          if (!stat?.isFile() || !stat.size) { skipped++; continue; }
          files.set(hashPath(file), file);
          if (files.size > 50000) throw Error('曲目超过 50000 首，请缩小扫描范围');
        }
      }
      writeJson(this.indexFile, [...files.values()]);
      this.files = files;
      return { tracks: this.list(), added: files.size - before, skipped };
    } finally { this.scanning = false; }
  }
  forget(id) {
    if (this.scanning) throw Error('请等待扫描完成');
    const files = new Map(this.load());
    files.delete(id);
    writeJson(this.indexFile, [...files.values()]);
    this.files = files;
    return this.list();
  }
  async file(id) {
    const file = this.load().get(id);
    if (!file) return null;
    const stat = await fs.promises.lstat(file).catch(() => null);
    if (!stat?.isFile() || !stat.size || await fs.promises.realpath(file).catch(() => '') !== file) return null;
    const ext = extension(file);
    return { file, size: stat.size, ext, type: TYPES[ext] };
  }
  async resolve(id) {
    const meta = await this.file(id);
    if (!meta) throw Error('本地文件不存在或已移动，请重新导入');
    return { cached: true, ext: meta.ext, size: meta.size, url: 'app://bundle/local/' + id };
  }
  async serve(request) {
    const id = new URL(request.url).pathname.split('/').pop();
    return mediaResponse(request, await this.file(id));
  }
}

module.exports = { LocalLibrary, describe };
