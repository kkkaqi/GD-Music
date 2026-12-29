/* 渲染进程 API 封装：拆掉 IPC 的 { ok, data } 信封 */
import { sourceHealth } from './source-health';
const b = window.bridge;

async function call(fn, params, label) {
  const res = await fn(params);
  if (!res || res.ok !== true) {
    throw Object.assign(new Error((res && res.error) || `${label || '请求'}失败`), {
      status: res?.status, retryAfterMs: res?.retryAfterMs, code: res?.code, trackOnly: res?.trackOnly,
    });
  }
  return res.data;
}

export const Api = {
  audio: {
    verify: () => call(b.audio.verify, undefined, '官网验证'),
    directory: reset => call(b.audio.directory, reset, '更改音乐目录'),
    status: () => call(b.audio.status, undefined, '读取下载进度'),
    retry: () => call(b.audio.retry, undefined, '重试下载'),
    folder: () => call(b.audio.folder, undefined, '打开音频目录'),
  },
  search: async (p) => {
    const started = Date.now();
    try {
      const data = await call(b.api.search, p, '搜索');
      if (data?.length) sourceHealth.success(p.source, 'search', Date.now() - started);
      return data;
    } catch (error) {
      sourceHealth.failure(p.source, 'search', error);
      throw error;
    }
  },
  url: (p) => call(b.api.url, p, '获取播放地址'),
  pic: (p) => call(b.api.pic, p, '获取封面'),
  lyric: (p) => call(b.api.lyric, p, '获取歌词'),
  playlist: (p) => call(b.api.playlist, p, '导入歌单'),
  quota: async () => {
    try {
      return await call(b.api.quota, undefined, '读取配额');
    } catch {
      return null;
    }
  },
  state: {
    load: () => call(b.state.load, undefined, '读取本地数据'),
    save: (s, unliked) => b.state.save(s, unliked),
    backups: () => call(b.state.backups, undefined, '加载备份'),
    backup: () => call(b.state.backup, undefined, '创建备份'),
    restore: id => call(b.state.restore, id, '恢复备份'),
  },
  library: {
    local: () => call(b.library.local, undefined, '读取本地音乐'),
    scan: () => call(b.library.scan, undefined, '扫描本地音乐'),
    forget: id => call(b.library.forget, id, '从列表移除'),
    export: () => call(b.library.export, undefined, '创建同步文件'),
    preview: () => call(b.library.preview, undefined, '读取同步文件'),
    sync: payload => call(b.library.sync, payload, '同步歌单'),
    duplicates: () => call(b.library.duplicates, undefined, '检查重复歌曲'),
  },
  app: {
    info: () => call(b.app.info, undefined, '读取应用信息'),
    updates: manual => call(b.app.updates, manual, '检查更新'),
    openExternal: (url) => b.app.openExternal(url),
    showUserData: () => b.app.showUserData(),
  },
  file: {
    exportText: (payload) => b.file.exportText(payload),
    exportJson: (payload) => call(b.file.exportJson, payload, '导出配置'),
    importJson: () => call(b.file.importJson, undefined, '读取配置'),
    downloadTrack: (payload) => call(b.file.downloadTrack, payload, '下载'),
  },
};
