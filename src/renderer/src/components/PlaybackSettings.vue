<script setup>
import { computed, ref } from 'vue';
import { S } from '../store';
import { player, setEqualizer, setTransition, setSleepTimer } from '../player';
import { bands, flat } from '../sound';
import { toast } from '../ui';

const presets = {
  原声: flat(), 人声: [-2, -1, 3, 2, 0], 低音: [5, 3, 0, -1, 0], 明亮: [-1, 0, 1, 3, 4],
};
const minutes = ref(30);
const until = computed(() => player.sleepUntil
  ? new Date(player.sleepUntil).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', hour12: false })
  : '');
function adjust(index, event) {
  const values = [...S.equalizer];
  values[index] = Number(event.target.value);
  setEqualizer(values);
}
function schedule() {
  if (!Number.isInteger(minutes.value) || minutes.value < 1 || minutes.value > 720) {
    toast('请输入 1 到 720 之间的整数分钟', 'err');
    return;
  }
  setSleepTimer(minutes.value);
  toast('将在 ' + until.value + ' 暂停播放', 'ok');
}
</script>

<template>
  <div class="prefs playback-settings">
    <h2>定时暂停</h2>
    <div class="pref timer">
      <span aria-live="polite">{{ until ? until + ' 暂停播放' : '暂未开启' }}<small>暂停后保留队列和进度，退出应用后计时取消</small></span>
      <div class="buttons">
        <label><input aria-label="定时分钟数" type="number" v-model.number="minutes" min="1" max="720" step="1" @keydown.enter="schedule" /> 分钟</label>
        <button class="btn ghost" @click="schedule">{{ until ? '重新计时' : '开始计时' }}</button>
        <button v-if="until" class="link-btn" @click="setSleepTimer(0)">取消</button>
      </div>
    </div>
    <h2>曲间过渡</h2>
    <label class="pref">
      <span>无缝播放<small>列表循环时提前缓冲下一首。网络或流格式不支持时按常规切歌</small></span>
      <input type="checkbox" :checked="S.gapless" @change="setTransition($event.target.checked, S.fadeSeconds)" />
    </label>
    <label class="pref">
      <span>淡入淡出<small>在歌曲开头和结尾逐渐改变音量</small></span>
      <select aria-label="淡入淡出" :value="S.fadeSeconds" @change="setTransition(S.gapless, Number($event.target.value))">
        <option :value="0">关闭</option><option v-for="n in 10" :key="n" :value="n">{{ n }} 秒</option>
      </select>
    </label>
    <h2>五段均衡器</h2>
    <div class="presets">
      <button v-for="(curve, name) in presets" :key="name" :aria-pressed="curve.every((v, i) => v === S.equalizer[i])"
        @click="setEqualizer(curve)">{{ name }}</button>
    </div>
    <p v-if="player.toneBypassed">当前音频使用原声，播放下一首支持的歌曲时启用均衡器。</p>
    <label v-for="(hz, i) in bands" :key="hz" class="band">
      <span>{{ hz >= 1000 ? hz / 1000 + ' kHz' : hz + ' Hz' }}</span>
      <input type="range" min="-10" max="10" step="1" :value="S.equalizer[i]" @input="adjust(i, $event)" />
      <output>{{ S.equalizer[i] > 0 ? '+' : '' }}{{ S.equalizer[i] }} dB</output>
    </label>
  </div>
</template>

<style scoped>
.timer { flex-wrap: wrap; }
.timer label, .playback-settings p { color: var(--txt-2); font-size: 13px; }
.timer input { font: inherit; padding: 7px 9px; border-radius: 8px; width: 78px; border: 1px solid var(--line); background: var(--bg); color: var(--txt); }
.presets { display: flex; gap: 8px; margin: 14px 0 12px; }
.presets button { font-weight: 550; color: var(--txt-2); border-radius: 16px; padding: 6px 18px; background: var(--bg); }
.presets button[aria-pressed="true"] { background: var(--accent-soft); color: var(--accent-2); }
.band { display: grid; grid-template-columns: 70px 1fr 60px; gap: 12px; align-items: center; min-height: 38px; font-size: 13px; color: var(--txt-2); }
.band output { text-align: right; font-variant-numeric: tabular-nums; }
.band input { width: 100%; height: 5px; accent-color: var(--accent); cursor: pointer; }
</style>
