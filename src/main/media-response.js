'use strict';
const fs = require('node:fs');
const { Readable } = require('node:stream');

// 调用者只传已由本机索引校验的路径，不用 URL 生成文件名。
function mediaResponse(request, meta) {
  if (!meta?.size) return new Response('Not found', { status: 404 });
  let start = 0, end = meta.size - 1;
  const range = request.headers.get('range');
  if (range) {
    const m = /^bytes=(\d*)-(\d*)$/.exec(range);
    if (!m || (!m[1] && !m[2])) return new Response(null, { status: 416 });
    if (!m[1]) start = Math.max(0, meta.size - Number(m[2]));
    else { start = Number(m[1]); if (m[2]) end = Math.min(Number(m[2]), end); }
    if (start > end || start >= meta.size) return new Response(null, { status: 416, headers: { 'Content-Range': 'bytes */' + meta.size } });
  }
  const headers = { 'Content-Type': meta.type, 'Content-Length': String(end - start + 1), 'Accept-Ranges': 'bytes' };
  if (range) headers['Content-Range'] = 'bytes ' + start + '-' + end + '/' + meta.size;
  const body = request.method === 'HEAD' ? null : Readable.toWeb(fs.createReadStream(meta.file, { start, end }));
  return new Response(body, { status: range ? 206 : 200, headers });
}
module.exports = { mediaResponse };
