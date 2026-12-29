'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { writeJson } = require('./snapshots');

const REPO = 'kkkaqi/GD-Music';
const DAY = 86_400_000;
function numbers(tag) {
  if (typeof tag !== 'string' || !/^v?\d{1,8}\.\d{1,8}\.\d{1,8}$/.test(tag)) throw Error('无法识别发布版本号');
  return tag.replace(/^v/, '').split('.').map(Number);
}

function compareRelease(current, latest) {
  const local = numbers(current);
  const next = numbers(latest);
  const change = next.findIndex((n, i) => n !== local[i]);
  return change !== -1 && next[change] > local[change];
}

class ReleaseChecker {
  constructor(dir, current, request = fetch, now = Date.now) {
    this.file = path.join(dir, 'release-check.json');
    this.current = current;
    this.request = request;
    this.now = now;
  }

  check(force = false) {
    if (!this.running) this.running = this.read(force).finally(() => { this.running = null; });
    return this.running;
  }

  result(tag) {
    const available = compareRelease(this.current, tag);
    return { current: this.current, latest: tag.replace(/^v/, ''), available,
      url: 'https://github.com/' + REPO + '/releases/tag/' + tag };
  }

  async read(force) {
    const time = this.now();
    if (!force) {
      let cached;
      try { cached = JSON.parse(fs.readFileSync(this.file, 'utf8')); }
      catch (err) { if (err.code !== 'ENOENT') console.warn('[update] 版本检查缓存不可读'); }
      if (cached && time >= cached.time && time - cached.time < DAY) {
        if (cached.failed) throw Error('上次版本检查失败，可手动重试');
        try { return this.result(cached.tag); }
        catch { /* 旧缓存无效，重新查询。 */ }
      }
    }
    let tag;
    try {
      const response = await this.request('https://api.github.com/repos/' + REPO + '/releases/latest', {
        headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'GD-Music-Desktop' },
        signal: AbortSignal.timeout(8000), redirect: 'error',
      });
      if (!response.ok) throw Error('无法查询正式版（HTTP ' + response.status + '）');
      const data = await response.json();
      if (data.prerelease || data.draft) throw Error('没有可用的正式版');
      tag = data.tag_name;
      numbers(tag);
    } catch (error) {
      this.cache({ time, failed: true });
      throw Error('检查更新失败，请稍后再试', { cause: error });
    }
    this.cache({ time, tag });
    return this.result(tag);
  }

  cache(value) {
    try { writeJson(this.file, value); }
    catch { console.warn('[update] 无法写入版本检查缓存'); }
  }
}

module.exports = { ReleaseChecker, compareRelease };
