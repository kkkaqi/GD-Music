const { test } = require('node:test');
const assert = require('node:assert/strict');
const { setup, ok } = require('./helpers/renderer.cjs');
test('临时封面失败不能永久缓存空结果', async () => {
  let calls = 0;
  const { a } = setup({ pic: async () => { if (++calls === 1) throw Error('temporary'); return ok({ url: 'https://example.test/cover.jpg' }); } });
  const track = { source: 'netease', pic_id: '123' };
  assert.equal(await a.coverUrl(track), '');
  assert.equal(await a.coverUrl(track), 'https://example.test/cover.jpg');
});
test('推荐搜索按音源隔离缓存', async () => {
  const { a } = setup({ search: async p => ok([{ id: p.source }]) });
  a.S.source = 'netease';
  assert.equal((await a.searchCurated('摇滚'))[0].id, 'netease');
  a.S.source = 'joox';
  assert.equal((await a.searchCurated('摇滚'))[0].id, 'joox');
});

test('重启后复用首页封面，隔离音源，过滤过期、失效或损坏的记录', () => {
  const values = new Map();
  const storage = {
    getItem: key => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
    removeItem: key => values.delete(key),
  };
  const url = 'https://example.test/pic.jpg';
  setup({}, storage).a.saveCardCover('netease', '摇滚', url);
  const { a } = setup({}, storage);
  assert.equal(a.savedCardCover('netease', '摇滚'), url);
  assert.equal(a.savedCardCover('joox', '摇滚'), '');
  const [key] = values.keys();
  values.set(key, JSON.stringify({ url, expires: Date.now() - 1 }));
  assert.equal(a.savedCardCover('netease', '摇滚'), '');
  values.set(key, '{');
  assert.equal(a.savedCardCover('netease', '摇滚'), '');
  a.saveCardCover('netease', '摇滚', '');
  assert.equal(values.size, 0);
  a.saveCardCover('netease', '摇滚', 'file:///test.jpg');
  assert.equal(values.size, 0);
});
