const assert = require('node:assert/strict');
const { ReleaseChecker } = require('../src/main/releases');

// 主进程与渲染进程使用真实 IPC，版本结果固定在测试进程，不访问 GitHub。
module.exports = async function testSettings({ js, waitFor, press }) {
  const pickers = await js(`Array.from(document.querySelectorAll('.pref select, .quality-btn, .search-opts select'),
    el => [getComputedStyle(el).appearance, getComputedStyle(el, '::picker(select)').appearance])`);
  assert.equal(pickers.length, 5);
  for (const styles of pickers) assert.deepEqual(styles, ['base-select', 'base-select']);
  assert.equal(await js("document.querySelector('.pref select[aria-label=首选音质]').value === document.querySelector('.quality-btn').value"), true);

  const original = ReleaseChecker.prototype.check;
  const results = ['v1.2.0', null, 'v1.1.1', 'v1.1.0'];
  const checker = new ReleaseChecker('', '1.1.1');
  ReleaseChecker.prototype.check = async manual => {
    assert.equal(manual, true);
    const tag = results.shift();
    if (!tag) throw Error('检查更新失败，请稍后再试');
    return checker.result(tag);
  };
  const check = async text => {
    await press('.check-update', '检查更新');
    await waitFor(`document.querySelector('[role=status] .top-toast')?.textContent.trim() === ${JSON.stringify(text)}`);
    assert.equal(await js("document.querySelectorAll('.top-toast').length"), 1);
    assert.equal(await js("getComputedStyle(document.querySelector('.top-toast')).pointerEvents"), 'none');
    assert.equal(await js("!!document.querySelector('dialog[open], .modal')"), false);
  };
  try {
    await check('发现新版本 v1.2.0');
    assert.equal(await js("document.querySelector('.check-update + .link-btn').textContent"), '查看新版');
    await check('检查更新失败，请稍后再试');
    assert.equal(await js("!!document.querySelector('.check-update + .link-btn')"), false);
    await check('已是最新版本');
    await check('暂无新版本');
    if (await js("matchMedia('(prefers-reduced-motion: no-preference)').matches")) {
      const fade = await js(`document.querySelector('.top-toast').getAnimations()
        .find(a => a.animationName === 'notice-out')?.effect.getTiming()`);
      assert.equal(fade.delay, 3000);
      assert.equal(fade.duration, 700);
    }
    await waitFor("!document.querySelector('.top-toast')");
    assert.match(await js("document.querySelector('.check-update').closest('.pref').textContent"), /最新正式版为 v1\.1\.0/);
    assert.equal(results.length, 0);
  } finally {
    ReleaseChecker.prototype.check = original;
  }
};
