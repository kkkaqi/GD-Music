import qualities from './qualities.json' with { type: 'json' };

export const descendingQuality = qualities.map(q => q.value).reverse();

export function favoriteQuality(track, fallback) {
  const value = track.downloadQuality;
  return value === 'highest' || descendingQuality.includes(value) ? value : fallback;
}

// 收藏时固定下载策略。与手选 999 区分，只有自动模式会逐档回退。
export function newFavorite(track, settings) {
  if (track.source === 'local') return { ...track };
  return { ...track, downloadQuality: settings.autoDownloadHighest === false ? settings.quality : 'highest' };
}
