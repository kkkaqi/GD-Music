const test = require('node:test');
const assert = require('node:assert/strict');
const os = require('node:os');
const fs = require('node:fs');
const path = require('node:path');
const { ReleaseChecker, compareRelease } = require('../src/main/releases');

test('only stable numeric tags in the project scheme compare as versions', () => {
  assert.equal(compareRelease('1.2.9', 'v1.2.10'), true);
  assert.equal(compareRelease('1.10.0', '1.2.14'), false);
  assert.equal(compareRelease('1.2.3', 'v1.2.3'), false);
  for (const tag of ['v1.3.0-alpha', 'v1.2.99/../../other', 'android-v1.2.4', 'v9', null]) {
    assert.throws(() => compareRelease('1.0.0', tag), /版本/);
  }
});

test('daily check is deduplicated and survives restart, a manual check bypasses the cache', async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-releases-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  let now = 1_800_000_000_000;
  let calls = 0;
  async function request(url, options) {
    assert.equal(url, 'https://api.github.com/repos/kkkaqi/GD-Music/releases/latest');
    assert.ok(options.signal instanceof AbortSignal);
    calls++;
    return Response.json({ tag_name: 'v1.2.10', html_url: 'https://example.org/' });
  }
  const check = () => new ReleaseChecker(dir, '1.2.2', request, () => now);
  const instance = check();
  const [one, two] = await Promise.all([instance.check(), instance.check()]);
  assert.deepEqual(one, two);
  assert.equal(one.available, true);
  assert.equal(one.latest, '1.2.10');
  assert.equal(one.url, 'https://github.com/kkkaqi/GD-Music/releases/tag/v1.2.10');
  assert.equal(calls, 1);
  now += 3600000;
  assert.equal((await check().check()).available, true);
  assert.equal(calls, 1);
  await check().check(true);
  assert.equal(calls, 2);
  now += 86400000;
  await check().check();
  assert.equal(calls, 3);
});

test('unavailable endpoint or malformed release is not success', async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gd-releases-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  for (const result of [new Response('', { status: 403 }), Response.json({tag_name:'v2.0.0',draft:true}),
      Response.json({tag_name: 'v2.0.0', prerelease:true}),Response.json({})]) {
    await assert.rejects(new ReleaseChecker(dir, '1.0.0', async () => result).check(true));
  }
});
