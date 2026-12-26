'use strict';

// 搜索只保存稳定的歌曲标识，播放时再获取有时效的音频地址。
async function get(endpoint, params, headers, method = 'GET') {
  const url = new URL(endpoint);
  if (params) url.search = new URLSearchParams(params);
  const res = await fetch(url, { method, headers, redirect: 'error', signal: AbortSignal.timeout(12000) });
  if (!res.ok) throw new Error('音源请求失败（HTTP ' + res.status + '）');
  return res;
}

function mediaUrl(value, domain) {
  try {
    const url = new URL(String(value).replace(/^http:/, 'https:'));
    if (url.protocol === 'https:' && !url.port && !url.username && !url.password &&
        url.hostname.endsWith('.' + domain)) return url.href;
  } catch { /* 缺少封面、歌词或音频地址 */ }
  return '';
}

const miguSearch = JSON.stringify({ song: 1, album: 0, singer: 0, tagSong: 1, mvSong: 0, bestShow: 1 });
const hashPattern = /^[a-f0-9]{32}$/i;
const street = 'https://www.streetvoice.cn';
const audius = 'https://api.audius.co/v1/tracks';

async function streetSearch(name, page, limit) {
  const { parse } = require('node-html-parser');
  const res = await get(street + '/search/', { q: name, type: 'song', page });
  const rows = parse(await res.text()).querySelectorAll('li.work-item.item_box');
  const tracks = new Map();
  for (const row of rows) {
    const id = row.querySelector('button.js-search')?.getAttribute('data-id');
    const title = row.querySelector('h4 a')?.text.trim();
    if (!/^\d+$/.test(id) || !title) continue;
    tracks.set(id, {
      id, name: title, artist: [row.querySelector('h5 a')?.text.trim()],
      pic_id: mediaUrl(row.querySelector('img')?.getAttribute('src'), 'streetvoice.cn'),
    });
  }
  return [...tracks.values()].slice(0, limit);
}

function miguAccess(row) {
  const standard = Array.isArray(row.rateFormats) ? row.rateFormats.filter(f => f?.formatType === 'PQ') : [];
  const vip = f => String(f.showTag || '').toLowerCase().includes('vip');
  if (row.chargeAuditions === '0' && standard.some(f => f.price === '0' && !vip(f))) return '';
  return standard.some(vip) ? 'VIP' : '受限';
}

async function search({ source, name, count, pages }) {
  const page = Math.max(1, Math.trunc(Number(pages)) || 1);
  const limit = Math.min(20, Math.max(1, Math.trunc(Number(count)) || 20));
  if (source === 'streetvoice') return streetSearch(name, page, limit);
  if (source === 'audius') {
    const res = await get(audius + '/search', { query: name, limit, offset: (page - 1) * limit });
    const { data } = await res.json();
    if (!Array.isArray(data)) throw new Error('Audius 搜索暂不可用');
    return data.filter(t => t?.title && t.id).map(t => ({
      access: t.is_streamable && !t.is_stream_gated ? '' : '受限',
      id: t.id, name: t.title, artist: [t.user?.name], pic_id: t.artwork?.['480x480'] || '',
    }));
  }
  if (source === 'kugou') {
    const res = await get('https://songsearch.kugou.com/song_search_v2', {
      keyword: name, page, pagesize: limit,
    });
    const data = await res.json();
    if (data.status !== 1 || !Array.isArray(data.data?.lists)) throw new Error('酷狗搜索暂不可用');
    return data.data.lists.filter(row => hashPattern.test(row?.FileHash) && row.SongName).map(row => ({
      access: Number(row.Privilege) === 0 && Number(row.PayType) === 0 ? '' : '受限',
      id: row.FileHash, name: row.SongName, artist: row.SingerName, album: row.AlbumName,
      pic_id: mediaUrl(row.Image?.replace('{size}', '400'), 'kugou.com'),
    }));
  }

  const res = await get('https://c.musicapp.migu.cn/v1.0/content/search_all.do', {
    text: name, pageNo: page, pageSize: 20, isCopyright: 1, sort: 1, searchSwitch: miguSearch,
  });
  const data = await res.json();
  if (data.code !== '000000') throw new Error('咪咕搜索暂不可用');
  const rows = data.songResultData?.result || [];
  return rows.filter(row => row?.name && /^\d+$/.test(row.contentId) && /^[\da-z]+$/i.test(row.copyrightId)).slice(0, limit).map(row => ({
    access: miguAccess(row),
    id: row.contentId + '-' + row.copyrightId, name: row.name,
    artist: row.singers?.map(s => s.name), album: row.albums?.[0]?.name,
    pic_id: mediaUrl(row.imgItems?.[0]?.img, 'migu.cn'),
    lyric_id: mediaUrl(row.lyricUrl, 'migu.cn'),
  }));
}

async function audio(source, id) {
  if (source === 'audius' && /^[a-zA-Z0-9_-]+$/.test(id)) {
    return { url: audius + '/' + id + '/stream' };
  }
  if (source === 'streetvoice' && /^\d+$/.test(id)) {
    const res = await get(street + '/api/v5/song/' + id + '/hls/file/', null, undefined, 'POST');
    return { url: mediaUrl((await res.json()).file, 'streetvoice.cn') };
  }
  if (source === 'kugou' && hashPattern.test(id)) {
    const res = await get('https://m.kugou.com/app/i/getSongInfo.php', { cmd: 'playInfo', hash: id });
    const data = await res.json();
    if (data.status === 1 && Number(data.privilege) === 0 && Number(data.pay_type) === 0 &&
        data.hash?.toLowerCase() === id.toLowerCase()) {
      return { url: mediaUrl(data.url, 'kugou.com'), br: data.bitRate, size: data.fileSize };
    }
  }
  if (source === 'migu' && /^\d+-[\da-z]+$/i.test(id)) {
    const [contentId, copyrightId] = id.split('-');
    const res = await get('https://app.c.nf.migu.cn/MIGUM3.0/strategy/pc/listen/v1.0', {
      scene: '', netType: '01', resourceType: '2', copyrightId, contentId, toneFlag: 'PQ',
    }, { channel: '0146951', Referer: 'https://music.migu.cn/' });
    const { code, data } = await res.json();
    if (code === '000000' && data?.url && !Number(data.auditionsLength) && !data.cannotCode) {
      return { url: mediaUrl(data.url, 'migu.cn'), br: 128 };
    }
  }
  return { url: '' };
}

async function lyrics(source, id) {
  if (source === 'audius') return '';
  if (source === 'streetvoice') {
    if (!/^\d+$/.test(id)) return '';
    const res = await get(street + '/api/v5/song/' + id + '/');
    return (await res.json()).lyrics || '';
  }
  if (source === 'migu') {
    const url = mediaUrl(id, 'musicapp.migu.cn');
    return url ? (await get(url)).text() : '';
  }
  if (!hashPattern.test(id)) return '';
  const match = await get('https://lyrics.kugou.com/search', { ver: 1, man: 'yes', client: 'pc', hash: id });
  const candidate = (await match.json()).candidates?.[0];
  if (!candidate?.accesskey) return '';
  const file = await get('https://lyrics.kugou.com/download', {
    ver: 1, client: 'pc', id: candidate.id, accesskey: candidate.accesskey, fmt: 'lrc', charset: 'utf8',
  });
  return Buffer.from((await file.json()).content || '', 'base64').toString('utf8');
}

async function request(params) {
  const { source, types, id } = params;
  switch (types) {
    case 'search': return search(params);
    case 'url': return audio(source, String(id));
    case 'lyric': return { lyric: await lyrics(source, String(id)) };
    case 'pic': {
      // Audius 封面分布在不同节点，仅交给渲染器按 HTTPS 图片加载。
      if (source === 'audius') return { url: /^https:\/\//i.test(id) ? id : '' };
      const domains = { kugou: 'kugou.com', migu: 'migu.cn', streetvoice: 'streetvoice.cn' };
      return { url: mediaUrl(id, domains[source]) };
    }
    default: throw new Error('该音源不支持此操作');
  }
}

module.exports = { request };
