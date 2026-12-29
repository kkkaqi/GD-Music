const test = require('node:test');
const assert = require('node:assert/strict');
const { track, setup, deferred, ok } = require('./helpers/renderer.cjs');
const turn = () => new Promise(resolve => setImmediate(resolve));
const second = { ...track, id:'2', name:'下一首' };
const ready = id => ok({ url:'app://bundle/local/' + id, cached:true, ext:'flac' });

test('timer pauses playback, can be cancelled and cannot start a delayed play', async () => {
  const stream = deferred();
  const { a, fire } = setup({ url: () => stream.promise });
  a.S.queue = [track];
  const playing = a.loadAndPlay(true);
  a.setSleepTimer(15);
  a.setSleepTimer(0);
  fire(15 * 60000);
  assert.equal(a.player.playing, true);
  a.setSleepTimer(1);
  fire(60000);
  stream.resolve(ready(1));
  await playing;
  assert.equal(a.audio.paused, true);
  assert.equal(a.player.playing, false);
  assert.equal(a.player.sleepUntil, 0);
  a.togglePlay();
  await turn();
  assert.equal(a.audio.paused, false);
  a.setSleepTimer(10);
  fire(600000);
  assert.equal(a.audio.paused, true);
});

test('DSP preferences validate outliers, persist and restore with library settings', () => {
  const { a } = setup();
  assert.deepEqual([...a.S.equalizer], [0,0,0,0,0]);
  assert.equal(a.S.gapless, false);
  assert.equal(a.S.fadeSeconds, 0);
  a.setEqualizer([11,0,-13,0,5]);
  a.setTransition(true, 3);
  const saved = JSON.parse(JSON.stringify(a.serialize()));
  assert.equal(saved.gapless, true);
  assert.equal(saved.fadeSeconds, 3);
  assert.deepEqual(saved.equalizer,[10,0,-10,0,5]);
  a.hydrate({ ...saved, equalizer:['wat'],fadeSeconds:-1,gapless:'true' });
  assert.equal(a.S.fadeSeconds, 0);
  assert.equal(a.S.gapless, false);
  assert.deepEqual([...a.S.equalizer], [0,0,0,0,0]);
  a.hydrate(saved);
  assert.deepEqual([...a.S.equalizer], saved.equalizer);
});

test('fade respects user volume, seek and pause without changing saved volume', async () => {
  const { a } = setup();
  a.S.queue = [track];
  a.setVolume(0.6);
  a.setTransition(false, 4);
  await a.loadAndPlay();
  a.audio.currentTime = 2;
  a.audio.emit('timeupdate');
  assert.ok(a.audio.volume > 0.2 && a.audio.volume < 0.52);
  a.audio.currentTime = 15;
  a.audio.emit('timeupdate');
  assert.equal(a.audio.volume, 0.6);
  a.audio.currentTime = 199;
  a.audio.emit('timeupdate');
  assert.ok(a.audio.volume < 0.3);
  assert.equal(a.S.volume, 0.6);
  a.setTransition(false, 0);
  assert.equal(a.audio.volume, 0.6);
});

test('seamless handover reuses a prepared source and old events cannot skip more songs', async () => {
  const calls = [];
  const { a } = setup({ url: async ({id}) => { calls.push(id); return ready(id); } });
  a.S.queue = [track, second];
  await a.loadAndPlay();
  const first = a.audio;
  first.currentTime = 197;
  first.emit('timeupdate');
  await turn();
  assert.deepEqual(calls, ['1']);
  a.setTransition(true, 0);
  first.emit('timeupdate');
  first.emit('timeupdate');
  await turn();
  assert.deepEqual(calls, ['1','2']);
  first.emit('ended');
  await turn();
  assert.notEqual(a.audio,first);
  assert.equal(a.audio.plays, 1);
  assert.equal(a.S.queueIndex, 1);
  first.emit('ended');
  first.emit('error');
  first.emit('pause');
  await turn();
  assert.deepEqual(calls, ['1','2']);
  assert.equal(a.player.playing,true);
  assert.equal(a.S.queueIndex,1);
});

test('preload discards an obsolete queue and failed preloads do not skip or toast', async () => {
  const { a } = setup({ url: async ({id}) => {
    if (id === '2') throw Error('unavailable');
    return ready(id);
  }});
  a.S.queue = [track, second];
  a.setTransition(true, 0);
  await a.loadAndPlay();
  a.audio.currentTime = 198;
  a.audio.emit('timeupdate');
  await turn();
  assert.equal(a.S.queueIndex, 0);
  assert.equal(a.player.playing, true);
  a.enqueue({ ...track, id: '3' }, true);
  a.audio.emit('ended');
  await turn();
  assert.ok(a.audio.src.endsWith('/3'));
  assert.equal(a.S.queueIndex,1);
});

test('a pause at the timer deadline cancels waiting retry and keeps the queue', async () => {
  const { a, fire } = setup({ url: async () => ({ok:false,error:'no audio'}) });
  a.S.queue = [{ ...track, artist:[] }, second];
  await a.loadAndPlay();
  a.setSleepTimer(1);
  fire(60000);
  fire(1500);
  assert.equal(a.S.queueIndex,0);
  assert.equal(a.player.playing,false);
});
