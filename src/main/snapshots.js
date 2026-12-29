'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');

const SNAPSHOT = /^gd-\d{13}-[0-9a-f-]{36}\.json$/;
const KEEP = 16;

function writeJson(file, value) {
  const tmp = file + '.' + randomUUID() + '.tmp';
  try {
    fs.writeFileSync(tmp, JSON.stringify(value), { flag: 'wx', flush: true });
    fs.renameSync(tmp, file);
  } catch (error) {
    fs.rmSync(tmp, { force: true });
    throw error;
  }
}

class Snapshots {
  constructor(dir, validate) {
    this.dir = path.join(dir, 'backups');
    this.validate = validate;
  }
  ids() {
    try {
      return fs.readdirSync(this.dir, { withFileTypes: true }).filter(item =>
        item.isFile() && SNAPSHOT.test(item.name)).map(item => item.name).sort().reverse();
    } catch (error) {
      if (error.code !== 'ENOENT') throw error;
      return [];
    }
  }
  read(id) {
    if (typeof id !== 'string' || !SNAPSHOT.test(id)) throw Error('备份名称无效');
    const file = path.join(this.dir, id);
    if (!fs.lstatSync(file).isFile()) throw Error('无法读取此备份');
    const raw = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (raw?.app !== 'gd-music' || raw.type !== 'snapshot' || raw.version !== 1 ||
      !Array.isArray(raw.data?.favorites) || !Array.isArray(raw.data?.playlists)) throw Error('备份格式无效');
    return this.validate(raw.data);
  }
  summary(id, data) {
    return { id, date: Number(id.slice(3, 16)), favorites: data.favorites.length, playlists: data.playlists.length };
  }
  save(data) {
    fs.mkdirSync(this.dir, { recursive: true });
    const ids = this.ids();
    const date = Math.max(Date.now(), Number(ids[0]?.slice(3, 16) || 0) + 1);
    const id = 'gd-' + date + '-' + randomUUID() + '.json';
    writeJson(path.join(this.dir, id), { app: 'gd-music', type: 'snapshot', version: 1, data: this.validate(data) });
    for (const old of ids.slice(KEEP - 1)) {
      try { fs.unlinkSync(path.join(this.dir, old)); }
      catch (error) { console.warn('清理旧备份失败', error.code); }
    }
    return this.summary(id, data);
  }
  list() {
    const rows = [];
    for (const id of this.ids()) {
      try { rows.push(this.summary(id, this.read(id))); }
      catch (error) { console.warn('跳过不可读的备份', error.code || error.name); }
    }
    return rows;
  }
}
module.exports = { Snapshots, writeJson };
