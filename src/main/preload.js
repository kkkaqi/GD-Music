'use strict';

const { contextBridge, ipcRenderer } = require('electron');

/** 渲染进程唯一可用的桥：全部走 IPC，不暴露 Node 能力 */

const invoke = (channel, payload) => ipcRenderer.invoke(channel, payload);
// 在加载页面脚本时并行取一次状态，后续显式读取仍走 IPC。
let firstState = invoke('state:load').catch(() => null);

contextBridge.exposeInMainWorld('bridge', {
  recognition: {
    open: () => invoke('recognition:open'),
    onResult: callback => {
      const handler = (_event, query) => callback(query);
      ipcRenderer.on('recognition:result', handler);
      return () => ipcRenderer.removeListener('recognition:result', handler);
    },
  },
  lyrics: {
    toggle: () => invoke('lyrics:toggle'),
    status: () => invoke('lyrics:status'),
    update: frame => ipcRenderer.send('lyrics:update', frame),
    onSettings: callback => {
      const handler = (_event, settings) => callback(settings);
      ipcRenderer.on('lyrics:settings', handler);
      return () => ipcRenderer.removeListener('lyrics:settings', handler);
    },
  },
  audio: {
    verify: () => invoke('audio:verify'),
    onVerificationRequired: callback => {
      const handler = () => callback();
      ipcRenderer.on('audio:verification-required', handler);
      return () => ipcRenderer.removeListener('audio:verification-required', handler);
    },
    directory: reset => invoke('audio:directory', { reset }),
    status: () => invoke('audio:status'),
    retry: () => invoke('audio:retry'),
    folder: () => invoke('audio:folder'),
  },
  api: {
    search: (params) => invoke('api:search', params),
    url: (params) => invoke('api:url', params),
    pic: (params) => invoke('api:pic', params),
    lyric: (params) => invoke('api:lyric', params),
    quota: () => invoke('api:quota'),
    playlist: (params) => invoke('api:playlist', params),
  },
  state: {
    load: async () => {
      const result = firstState;
      firstState = null;
      return (await result) ?? invoke('state:load');
    },
    save: (state, unliked) => invoke('state:save', { state, unliked }),
    backups: () => invoke('state:backups'),
    backup: () => invoke('state:backup'),
    restore: id => invoke('state:restore', { id }),
  },
  library: {
    local: () => invoke('local:list'),
    scan: () => invoke('local:scan'),
    forget: id => invoke('local:forget', { id }),
    export: () => invoke('library:export'),
    preview: () => invoke('library:preview'),
    sync: payload => invoke('library:sync', payload),
    duplicates: () => invoke('library:duplicates'),
  },
  win: {
    beginGesture: params => invoke('win:begin-gesture', params),
    updateGesture: () => ipcRenderer.send('win:update-gesture'),
    endGesture: () => ipcRenderer.send('win:end-gesture'),
    minimize: () => invoke('win:minimize'),
    toggleMaximize: () => invoke('win:toggle-maximize'),
    close: () => invoke('win:close'),
    isMaximized: () => invoke('win:is-maximized'),
    onMaximized: (cb) => {
      const handler = (_e, value) => cb(value);
      ipcRenderer.on('win:maximized', handler);
      return () => ipcRenderer.removeListener('win:maximized', handler);
    },
  },
  media: {
    onCommand: (cb) => {
      ipcRenderer.on('media:command', (_e, cmd) => cb(cmd));
    },
  },
  app: {
    onBeforeQuit: callback => {
      const handler = async () => {
        try { await callback(); }
        finally { ipcRenderer.send('app:ready-quit'); }
      };
      ipcRenderer.on('app:before-quit', handler);
      return () => ipcRenderer.removeListener('app:before-quit', handler);
    },
    info: () => invoke('app:info'),
    updates: manual => invoke('app:updates', { manual }),
    openExternal: (url) => invoke('shell:open', { url }),
    showUserData: () => invoke('shell:show-userdata'),
  },
  file: {
    exportText: (payload) => invoke('file:export-text', payload),
    exportJson: (payload) => invoke('file:export-json', payload),
    importJson: () => invoke('file:import-json'),
    downloadTrack: (payload) => invoke('file:download-track', payload),
  },
});
