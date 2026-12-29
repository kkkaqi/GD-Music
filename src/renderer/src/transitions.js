import { Api } from './api';
import { S, keyOf } from './store';
import { gainAt, disconnectTone, sameOriginAudio } from './sound';

export function createElement() {
  const audio = new Audio();
  audio.preload = 'auto';
  return audio;
}

export function disposeElement(element) {
  element.pause();
  element.removeAttribute('src');
  element.load();
  disconnectTone(element);
}

export function configureStream(element, url, bypassTone = false) {
  // 不支持 CORS 的流仍可使用普通 audio 播放，不能交给 WebAudio，否则会静音。
  element.crossOrigin = !bypassTone && window.AudioContext && S.equalizer.some(Boolean)
    && !sameOriginAudio(url) ? 'anonymous' : null;
  element.src = url;
  element.load();
}

let preload;
function target() {
  if (!S.gapless || S.mode !== 'order' || S.queue.length < 2) return null;
  const index = (S.queueIndex + 1) % S.queue.length;
  const track = S.queue[index];
  if (track.access || track.source === 'streetvoice') return null;
  return { index, track, key: keyOf(track) + '/' + S.quality + '/' + index };
}

export function cancelPreload() {
  if (preload?.element) disposeElement(preload.element);
  preload = null;
}

export function consumePreload() {
  const pending = preload;
  if (!pending?.element || pending.key !== target()?.key || pending.element.error) {
    cancelPreload();
    return null;
  }
  preload = null;
  return pending;
}

export function prepareNext(audio) {
  const candidate = target();
  if (preload && preload.key !== candidate?.key) cancelPreload();
  const remaining = audio.duration - audio.currentTime;
  if (!candidate || preload || audio.paused || !(remaining > 0 && remaining <= 8)) return;
  const pending = preload = candidate;
  const { track } = pending;
  // 只能提前解析下一首一次。失败留给正常播放流程处理，不提前换源或跳歌。
  Api.url({ source: track.source, id: track.id, url_id: track.url_id, br: S.quality, purpose: 'preload' })
    .then(data => {
      if (pending !== preload || pending.key !== target()?.key || !data.url) return;
      const element = createElement();
      configureStream(element, data.url);
      pending.data = data;
      pending.element = element;
    }).catch(() => { pending.failed = true; });
}

let frame;
export function updateGain(audio, volume = S.volume) {
  const gain = gainAt(audio.currentTime, audio.duration, S.fadeSeconds);
  audio.volume = Math.min(1, Math.max(0, volume * gain));
}

export function stopFade() {
  if (frame != null) window.cancelAnimationFrame(frame);
  frame = null;
}

export function startFade(audio) {
  stopFade();
  updateGain(audio);
  if (!S.fadeSeconds || !window.requestAnimationFrame || audio.paused) return;
  const step = () => {
    if (audio.paused || !S.fadeSeconds) return;
    updateGain(audio);
    if (audio.currentTime < S.fadeSeconds || audio.duration - audio.currentTime <= S.fadeSeconds + 0.4) {
      frame = window.requestAnimationFrame(step);
    } else frame = null;
  };
  frame = window.requestAnimationFrame(step);
}
