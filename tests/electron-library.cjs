const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');

// 与主套件共用隔离的配置和无声 WAV，系统选择器仅暴露临时目录。
module.exports = async function testLibrary({ dir, dialog, wc, waitFor, wav, checks }) {
  const js = code => wc.executeJavaScript(code, true);
  const press = async (selector, label) => {
    const clicked = await js('(()=>{const b=Array.from(document.querySelectorAll(' + JSON.stringify(selector)
      + ')).find(b=>b.textContent.trim()===' + JSON.stringify(label) + ');if(!b||b.disabled)return false;b.click();return true})()');
    assert.ok(clicked, '缺少可操作的控件 ' + label);
  };
  const menu = label => press('.menu-item', label);
  const tab = label => press('.settings nav button', label);
  const capture = async name => {
    await new Promise(resolve => setTimeout(resolve, 120));
    const image = await wc.capturePage();
    fs.writeFileSync(path.join(dir, name + '.png'), image.toPNG());
    assert.equal(await js("document.querySelector('.content')?.scrollWidth > document.querySelector('.content')?.clientWidth + 1"), false);
  };
  await menu('设置');
  await waitFor("!!document.querySelector('.settings .pref select')");
  await capture('settings');
  await require('./electron-settings.cjs')({ js, waitFor, press });
  checks.push('styled selectors and non-blocking release notices that disappear automatically');
  await tab('音源管理');
  await waitFor("document.querySelectorAll('.source-line:not(.headings)').length===12");
  const first = await js("document.querySelector('.source-line strong').textContent.slice(2)");
  await js("document.querySelector('.source-line .arrows button:last-child').click()");
  await waitFor("!document.querySelector('.source-head .btn').disabled");
  assert.notEqual(await js("document.querySelector('.source-line strong').textContent.slice(2)"), first);
  await capture('sources');
  await js("document.querySelector('.source-head .btn').click()");
  await tab('播放与音效');
  await waitFor("document.querySelectorAll('.band input').length===5");
  assert.equal(await js("getComputedStyle(document.querySelector('.playback-settings select')).appearance"), 'base-select');
  await press('.presets button','人声');
  assert.equal(await js("document.querySelectorAll('.band input')[2].value"), '3');
  await press('.timer button','开始计时');
  await waitFor("!!document.querySelector('.timer .link-btn')");
  await capture('sound');
  await press('.timer button','取消');
  await tab('备份与同步');
  await waitFor("[...document.querySelectorAll('.settings .btn')].some(b=>b.textContent==='立即备份' && !b.disabled)");
  await press('.settings .btn','立即备份');
  await waitFor("[...document.querySelectorAll('.settings .btn')].some(b=>b.textContent==='恢复' && !b.disabled)");
  await capture('backups');
  await tab('播放与音效');
  await press('.presets button','低音');
  await tab('备份与同步');
  await waitFor("[...document.querySelectorAll('.settings .btn')].some(b=>b.textContent==='恢复' && !b.disabled)");
  await press('.settings .btn','恢复');
  await waitFor("!!document.querySelector('.modal .btn.primary')");
  await js("document.querySelector('.modal .btn.primary').click()");
  await waitFor("!document.querySelector('.modal') && !document.querySelector('.settings .btn').disabled");
  await tab('播放与音效');
  assert.equal(await js("document.querySelectorAll('.band input')[2].value"), '3');
  await press('.presets button','原声');
  checks.push('real source ordering, EQ, sleep timer and restoring settings through backup UI');

  const files = path.join(dir, 'imported');
  fs.mkdirSync(files);
  const one = path.join(files, '01 试听 - 甲.wav');
  fs.writeFileSync(one, wav);
  fs.writeFileSync(path.join(files, '02 试听 - 乙.wav'), wav);
  const previous = dialog.showOpenDialog;
  const previousSave = dialog.showSaveDialog;
  dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [files] });
  try {
    await tab('常规');
    await press('.settings .btn', '更改目录');
    await waitFor("window.bridge.audio.status().then(r=>r.data.directory.endsWith('imported'))");
    await press('.settings .link-btn', '恢复默认');
    await waitFor("window.bridge.audio.status().then(r=>r.data.directory.endsWith('音乐'))");
    await tab('备份与同步');
    const shared = path.join(dir, 'shared.json');
    const sample = require('../android/app/src/test/resources/library-v1.json');
    // 同一个跨端文件样例。只保留其中明确标为不自动下载的收藏。
    fs.writeFileSync(shared, JSON.stringify({ ...sample, favorites: sample.favorites.filter(t => t.access) }));
    dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [shared] });
    const exported = path.join(dir, 'merged.json');
    dialog.showSaveDialog = async () => ({ canceled: false, filePath: exported });
    const checkSync = async expected => {
      await waitFor("!!document.querySelector('.settings .btn.primary:not(:disabled)')");
      await press('.settings .btn', '选择文件同步');
      await waitFor("!!document.querySelector('.modal .btn.primary')");
      assert.ok((await js("document.querySelector('.modal').textContent")).includes(expected));
      await js("document.querySelector('.modal .btn.primary').click()");
      await waitFor("!document.querySelector('.modal') && !document.querySelector('.settings .btn').disabled");
    };
    await checkSync('新增 1 首收藏、1 张歌单');
    await checkSync('新增 0 首收藏、0 张歌单');
    await press('.settings .btn', '创建文件');
    await waitFor("!document.querySelector('.settings .btn').disabled");
    const merged = JSON.parse(fs.readFileSync(exported));
    assert.deepEqual(merged, JSON.parse(fs.readFileSync(shared)));
    assert.ok(merged.playlists.some(p => p.id === 'smoke'));
    assert.equal(merged.playlists.filter(p => p.id === 'demo').length, 1);
    assert.equal(merged.favorites.filter(t => t.access === 'VIP').length, 1);
    assert.doesNotMatch(JSON.stringify(merged), /musicFolder|gd-smoke-|deleteOnUnlike/);
    await press('.settings .btn', '开始检查');
    await waitFor("document.querySelector('.settings').textContent.includes('组可能重复的歌曲')");
    checks.push('directory choice, shared Android fixture UI merge, writeback, idempotence and duplicate scan');

    dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [files] });
    await menu('本地音乐');
    await waitFor("!!document.querySelector('.local-view .btn.primary')");
    await js("document.querySelector('.local-view .btn.primary').click()");
    await waitFor("document.querySelector('.local-view').textContent.includes('01 试听')");
    await capture('local-music');
    await js("(async()=>{const result=await window.bridge.library.local(); if(!result.ok) throw Error(result.error);const p=smokeHarness;p.S.mode='order';p.setTransition(true,1);p.setEqualizer([0,3,0,0,0]);p.setQueue(result.data,0,false);await p.loadAndPlay(true);window.testFirst=p.audio})()");
    await waitFor("smokeHarness.audio.src.startsWith('app://bundle/local/') && !smokeHarness.audio.paused && smokeHarness.audio.readyState>=2");
    assert.equal(await js("smokeHarness.player.toneBypassed"), false);
    await js('smokeHarness.audio.currentTime = 97');
    await waitFor("smokeHarness.audio.currentTime > 97.3");
    await js('smokeHarness.audio.currentTime = 99.6');
    await waitFor("smokeHarness.S.queueIndex===1 && !smokeHarness.audio.paused && smokeHarness.audio.currentTime>0");
    assert.equal(await js("window.testFirst !== smokeHarness.audio"), true);
    assert.equal(await js("smokeHarness.player.toneBypassed"), false);
    await js("smokeHarness.setTransition(false,0);smokeHarness.setEqualizer([0,0,0,0,0]);smokeHarness.clearQueue()");
    assert.deepEqual(fs.readFileSync(one), wav);
    checks.push('local scan, app protocol, Web Audio and real prepared-track handover');
  } finally {
    dialog.showOpenDialog = previous;
    dialog.showSaveDialog = previousSave;
  }
};
