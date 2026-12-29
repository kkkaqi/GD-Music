import { reactive } from 'vue';
import sources from '../../shared/music-sources.json';

const FRESH_MS = 15 * 60_000;
const key = (id, role) => id + ':' + role;

// 按搜索和播放分别记录。无结果、缺少单曲和本地文件不能证明平台故障。
export class SourceHealth {
  constructor(now = Date.now) {
    this.now = now;
    this.entries = reactive(new Map());
  }

  success(id, role, latency) {
    const prev = this.status(id, role);
    const ms = Math.max(0, Math.round(latency));
    const smooth = prev?.ms == null ? ms : Math.round(prev.ms * 0.35 + ms * 0.65);
    this.entries.set(key(id, role), { state: '正常', last: this.now(), ms: smooth, failures: 0 });
  }

  failure(id, role, error) {
    if (error.trackOnly || error.name === 'AbortError' || error.code === 'GD_VERIFICATION_REQUIRED') return;
    const now = this.now();
    const failures = (this.status(id, role).failures || 0) + 1;
    const limited = error.status === 429;
    const unavailable = failures >= 2 || [403, 503, 521].includes(error.status) || error.code === 'GD_UNAVAILABLE';
    const retry = Math.max(Number(error.retryAfterMs) || 0, limited ? 60_000 : unavailable ? 30_000 : 0);
    this.entries.set(key(id, role), { state: limited ? '限流' : retry ? '暂不可用' : '异常',
      last: now, until: now + retry, failures });
  }

  status(id, role) {
    const entry = this.entries.get(key(id, role));
    const now = this.now();
    if (entry?.until > now) return { ...entry, remaining: Math.ceil((entry.until - now) / 1000) };
    if (!entry || now - entry.last > FRESH_MS || entry.until > entry.last) return { state: '未检测' };
    return entry;
  }

  rank(ids, order = [], role = 'play') {
    const cost = id => {
      const state = this.status(id, role);
      if (state.remaining || role === 'play' && this.status(id, 'search').remaining) return Infinity;
      if (order.length) return order.includes(id) ? order.indexOf(id) : order.length;
      if (state.state === '正常') return Math.min(60_000, state.ms) + (this.now() - state.last) / 1000;
      return state.state === '异常' ? 90_000 : 70_000;
    };
    return ids.map(id => ({ id, cost: cost(id) })).filter(s => Number.isFinite(s.cost))
      .sort((a, b) => a.cost - b.cost).map(s => s.id);
  }
}

export const sourceHealth = new SourceHealth();

export function sourceOrder(order) {
  const ids = sources.filter(s => s.open).map(s => s.value);
  return [...new Set([...(Array.isArray(order) ? order : []), ...ids])].filter(id => ids.includes(id));
}

export function streamInfo(track, data) {
  const name = sources.find(s => s.value === track.source)?.label.split('（')[0];
  const platform = track.source === 'local' ? '本地音乐' : name || track.source;
  const ext = data.ext || String(data.url).match(/\.(flac|aac|m4a|ogg|opus|mp3|wav|webm|m3u8)(?:$|[?#])/i)?.[1];
  const format = ext === 'm3u8' ? 'HLS' : ext && ext !== 'audio' ? ext.toUpperCase() : '';
  const br = Number(data.actualBr === undefined ? data.br : data.actualBr);
  const quality = br === 999 || br === 740 ? (br === 999 ? '24bit' : '16bit') + ' 无损' :
    br > 0 ? Math.round(br > 10000 ? br / 1000 : br) + ' kbps' : '';
  return [data.cached && track.source !== 'local' ? '本地 · ' + platform : platform, format, quality].filter(Boolean).join(' · ');
}
