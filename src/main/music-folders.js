'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { createHash } = require('node:crypto');
const { writeJson } = require('./snapshots');

// 索引与备份只记录目录编号。切换目录不迁移旧文件，也不接收渲染进程传来的路径。
const keyFor = target => createHash('sha256').update(target).digest('hex');
const unavailable = cause => Object.assign(Error('音乐存储目录不可用，请检查磁盘后重试', { cause }), { code: 'MUSIC_FOLDER' });

class MusicFolders {
  constructor(root) {
    this.file = path.join(root, 'directories.json');
    this.defaultDir = path.join(root, '音乐');
    this.selected = '';
    this.paths = {};
    this.error = '';
    try {
      const { selected, paths } = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      if (typeof selected !== 'string' || !paths || typeof paths !== 'object' || Array.isArray(paths)
        || (selected && !Object.hasOwn(paths, selected))
        || Object.entries(paths).some(([key, value]) => typeof value !== 'string' || !path.isAbsolute(value) || keyFor(value) !== key))
        throw Error('无效的目录记录');
      this.paths = paths;
      this.selected = selected;
    } catch (error) {
      if (error.code !== 'ENOENT') this.error = '音乐目录配置异常，请检查数据目录';
    }
  }
  get current() {
    return this.paths[this.selected] || this.defaultDir;
  }
  resolve(id) {
    if (!id) return this.defaultDir;
    const folder = this.paths[id];
    try {
      if (typeof id === 'string' && Object.hasOwn(this.paths, id) && fs.lstatSync(folder).isDirectory()
        && fs.realpathSync(folder) === folder) return folder;
    } catch (error) { throw unavailable(error); }
    throw unavailable();
  }
  target() {
    if (this.error) throw Object.assign(Error(this.error), { code: 'MUSIC_FOLDER' });
    return this.resolve(this.selected);
  }
  open() {
    const folder = this.target();
    if (!this.selected) fs.mkdirSync(folder, { recursive: true });
    return folder;
  }
  choose(folder) {
    const target = folder ? fs.realpathSync(folder) : this.defaultDir;
    if (target === this.defaultDir) return this.select('');
    if (!fs.lstatSync(target).isDirectory()) throw Error('请选择音乐文件夹');
    fs.accessSync(target, fs.constants.W_OK);
    const id = keyFor(target);
    return this.select(id, { ...this.paths, [id]: target });
  }
  select(selected, paths = this.paths) {
    if (this.error) throw Error(this.error);
    if (typeof selected !== 'string' || (selected && !Object.hasOwn(paths, selected))) throw unavailable();
    if (selected === this.selected) return this.current;
    fs.mkdirSync(path.dirname(this.file), { recursive: true });
    writeJson(this.file, { selected, paths });
    this.selected = selected;
    this.paths = paths;
    return this.current;
  }
}
module.exports = { MusicFolders };
