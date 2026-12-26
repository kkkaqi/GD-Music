'use strict';

// 只读取公开目录的曲目信息。不能把预览、购买链接或视频页面当成音频地址。
const catalogs = {
  netease: ['网易云目录', q => 'https://music.163.com/api/search/get/web?type=1&offset=0&limit=20&s=' + q],
  apple: ['Apple 香港目录', q => 'https://itunes.apple.com/search?media=music&entity=song&limit=20&country=HK&term=' + q],
  bilibili: ['B站音乐视频', q => 'https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=' + q + '&page=1&tids=3'],
  qobuz: ['Qobuz 美国目录', q => 'https://www.qobuz.com/us-en/search/tracks/' + q],
  ytmusic: ['YouTube 视频', q => 'https://www.youtube.com/results?search_query=' + q + '%20music'],
};

function parseTracks(source, text) {
  if (source === 'qobuz') {
    const html = require('node-html-parser').parse(text);
    const attr = 'data-eqho--modules--purchase-modal-launcher-url-value';
    const items = html.querySelectorAll('.ListItem');
    if (!items.length) throw Error('Qobuz 目录无可识别的曲目');
    return items.map(row => {
      const [artist, album] = (row.querySelector('.ListItem__artists')?.text || '').split('•');
      return {
        id: row.querySelector('[' + attr + ']')?.getAttribute(attr)?.match(/\/track\/(\d+)$/)?.[1],
        name: row.querySelector('.ListItem__title')?.text.trim(), artist: artist.trim(), album: album?.trim(),
      };
    });
  }
  if (source === 'ytmusic') {
    const json = text.split('var ytInitialData = ')[1]?.split('</script>')[0].trim().replace(/;$/, '');
    if (!json) throw Error('YouTube 视频目录暂不可用');
    const sections = JSON.parse(json).contents.twoColumnSearchResultsRenderer.primaryContents.sectionListRenderer.contents;
    return sections.flatMap(s => s.itemSectionRenderer?.contents || []).map(row => {
      const v = row.videoRenderer;
      return { id: v?.videoId, name: v?.title?.runs?.[0]?.text, artist: v?.ownerText?.runs?.[0]?.text };
    });
  }
  const data = JSON.parse(text);
  if (source === 'netease' && data.code === 200) {
    if (data.result?.songCount === 0) return [];
    return data.result.songs.map(s => ({
      id: s.id, name: s.name, artist: s.artists?.map(a => a.name), album: s.album?.name, fee: s.fee,
    }));
  }
  if (source === 'apple') return data.results.map(s => ({
    id: s.trackId, name: s.trackName, artist: s.artistName, album: s.collectionName,
  }));
  if (source === 'bilibili' && data.code === 0) {
    const { parse } = require('node-html-parser');
    if (data.data?.numResults === 0) return [];
    return data.data.result.map(s => ({
      id: s.bvid, name: parse(s.title || '').text, artist: s.author, access: Number(s.is_pay) ? '付费' : '',
    }));
  }
  throw Error('备用目录暂不可用');
}

async function search({ source, name, count }) {
  const [catalog, url] = catalogs[source];
  if (source === 'qobuz' && /^\.{1,2}$/.test(name)) return [];
  const res = await fetch(url(encodeURIComponent(name)), {
    signal: AbortSignal.timeout(12000),
  });
  if (!res.ok) throw Error(catalog + '不可用（HTTP ' + res.status + '）');
  const chunks = [];
  let size = 0;
  for await (const chunk of res.body) {
    size += chunk.length;
    if (size > 4 * 1024 * 1024) throw Error('目录响应过大');
    chunks.push(chunk);
  }
  const tracks = parseTracks(source, Buffer.concat(chunks).toString('utf8'));
  return tracks.filter(t => t.id && t.name?.trim()).slice(0, Math.min(20, Math.max(1, Number(count) || 20)))
    .map(t => ({ ...t, catalog }));
}

module.exports = { supports: source => Object.hasOwn(catalogs, source), search };
