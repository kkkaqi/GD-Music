'use strict';
const { portable, SyncFile, duplicates } = require('./library-sync');
const { writeJson } = require('./snapshots');
const { favoriteQuality, newFavorite } = require('../shared/favorite-quality.mjs');

// 让首屏、同步和后台任务都读取最新的曲库。仅主进程决定本机存储目录。
function registerLibrary({ handle, getWindow, dialog, store, audioCache, localMusic }) {
  const syncFile = new SyncFile();
  let libraryState;
  let notice = '';

  function activate(state) {
    if (typeof state.musicFolder === 'string') {
      try { audioCache.folders.select(state.musicFolder); }
      catch (error) { notice += '已恢复曲库，音乐目录未能还原。' + error.message; }
    }
    // 老版本未在歌曲上记录音质，沿用上次保存的选择，避免切换设置后整库重新排队。
    const favorites = state.favorites.map(t => t.source === 'local' ? t
      : { ...t, downloadQuality: favoriteQuality(t, state.quality) });
    libraryState = { ...state, favorites, musicFolder: audioCache.folders.selected };
    return libraryState;
  }
  function currentLibrary() {
    if (!libraryState) {
      const saved = store.load();
      notice = store.notice();
      return activate(saved);
    }
    return libraryState;
  }
  function save(state) {
    const next = { ...state, musicFolder: audioCache.folders.selected };
    store.save(next);
    libraryState = next;
  }
  handle('state:load', () => ({ ...currentLibrary(), recoveryNotice: notice }));
  handle('state:save', ({ state, unliked }) => {
    save(state);
    audioCache.syncFavorites(state.favorites, state.quality, state.deleteOnUnlike === true ? unliked : null);
    return true;
  });
  handle('state:restore', ({ id }) => {
    const saved = store.restore(id);
    notice = store.notice();
    const state = activate(saved);
    audioCache.syncFavorites(state.favorites, state.quality);
    return { ...state, recoveryNotice: notice };
  });
  handle('state:backups', () => store.listBackups());
  handle('local:list', () => localMusic.list());
  handle('local:forget', ({ id }) => localMusic.forget(id));
  handle('local:scan', async () => {
    const { canceled, filePaths } = await dialog.showOpenDialog(getWindow(), {
      title: '扫描音乐文件夹（包含子目录）', properties: ['openDirectory'],
    });
    if (canceled || !filePaths.length) return null;
    return localMusic.scan(filePaths[0]);
  });
  handle('audio:directory', async ({ reset }) => {
    const choose = path => {
      const previous = currentLibrary();
      const directory = audioCache.chooseDirectory(path);
      save(previous);
      store.commit();
      return directory;
    };
    if (reset) return choose(null);
    const { canceled, filePaths } = await dialog.showOpenDialog(getWindow(), {
      title: '为今后收藏的音乐选择存储位置', properties: ['openDirectory', 'createDirectory'],
    });
    if (canceled || !filePaths.length) return null;
    return choose(filePaths[0]);
  });
  handle('library:export', async () => {
    const { canceled, filePath } = await dialog.showSaveDialog(getWindow(), {
      title: '创建跨端同步文件', defaultPath: 'GD-Music-Library.json',
      filters: [{ name: 'GD Music 同步文件', extensions: ['json'] }],
    });
    if (canceled || !filePath) return false;
    writeJson(filePath, portable(currentLibrary()));
    return true;
  });
  handle('library:preview', async () => {
    const { canceled, filePaths } = await dialog.showOpenDialog(getWindow(), {
      title: '选择跨端同步文件', properties: ['openFile'],
      filters: [{ name: 'GD Music 同步文件', extensions: ['json'] }],
    });
    if (canceled || !filePaths.length) return null;
    return syncFile.preview(filePaths[0], currentLibrary());
  });
  handle('library:sync', async ({ id, writeBack }) => {
    store.backup();
    const change = await syncFile.commit(id, currentLibrary, writeBack === true);
    const current = currentLibrary();
    change.favorites = change.favorites.map(t => t.downloadQuality == null ? newFavorite(t, current) : t);
    const state = { ...current, ...change };
    save(state);
    store.commit();
    audioCache.syncFavorites(state.favorites, state.quality);
    return change;
  });
  handle('library:duplicates', () => {
    const state = currentLibrary();
    return [{ name: '我的喜欢', tracks: state.favorites }, ...state.playlists,
      { name: '本地音乐', tracks: localMusic.list() }].flatMap(list =>
      duplicates(list.tracks).map(tracks => ({ name: list.name, tracks })));
  });
  handle('state:backup', () => store.backup());
  return currentLibrary;
}
module.exports = { registerLibrary };
