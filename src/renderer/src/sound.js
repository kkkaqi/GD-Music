// 两端统一采用相同频点、增益范围及对称的淡入淡出包络。
export const bands = [60, 250, 1000, 4000, 12000];
export const flat = () => bands.map(() => 0);

export function normalizeBands(values) {
  if (!Array.isArray(values) || values.length !== bands.length || !values.every(Number.isFinite)) return flat();
  return values.map(n => Math.max(-10, Math.min(10, Math.round(n))));
}

export function fadeSeconds(value) {
  return Number.isFinite(value) ? Math.min(10, Math.max(0, Math.round(value))) : 0;
}

export function gainAt(time, duration, fade) {
  if (!fade) return 1;
  if (!Number.isFinite(duration) || duration <= 0) return Math.min(1, Math.max(0, time / fade));
  return Math.max(0, Math.min(1, Math.min(time, duration - time) / Math.min(fade, duration / 2)));
}

// 一个元素在整个生命周期只能绑定一个 MediaElementSource。切回不支持跨域的流时必须换元素。
const graphs = new WeakMap();
let context;
export function routed(audio) {
  return graphs.has(audio);
}

export function sameOriginAudio(url) {
  return /^(app:\/\/bundle\/(audio-cache|local)\/|blob:|data:audio\/)/.test(url);
}

export function connectTone(audio, values) {
  const enabled = values.some(Boolean);
  if (!enabled && !routed(audio)) return true;
  if (!window.AudioContext) return false;
  if (!routed(audio) && !sameOriginAudio(audio.src) && audio.crossOrigin !== 'anonymous') return false;
  try {
    if (!context) context = new window.AudioContext();
    if (context.state === 'suspended') context.resume().catch(() => {});
    let graph = graphs.get(audio);
    if (!graph) {
      const filters = bands.map(frequency => {
        const filter = context.createBiquadFilter();
        filter.type = 'peaking';
        filter.frequency.value = Math.min(frequency, context.sampleRate * 0.48);
        filter.Q.value = 1;
        return filter;
      });
      const preamp = context.createGain();
      const source = context.createMediaElementSource(audio);
      let tail = source.connect(preamp);
      for (const filter of filters) tail = tail.connect(filter);
      tail.connect(context.destination);
      graph = { source, preamp, filters };
      graphs.set(audio, graph);
    }
    const now = context.currentTime;
    const headroom = Math.max(...values, 0);
    graph.preamp.gain.setTargetAtTime(10 ** (-headroom / 20), now, 0.018);
    graph.filters.forEach((filter, i) => filter.gain.setTargetAtTime(values[i], now, 0.018));
    return true;
  } catch (error) {
    console.warn('[audio] 均衡器未能启用', error.name);
    return false;
  }
}

export function disconnectTone(audio) {
  const graph = graphs.get(audio);
  if (!graph) return;
  graph.source.disconnect();
  graph.preamp.disconnect();
  graph.filters.forEach(f => f.disconnect());
  graphs.delete(audio);
}
