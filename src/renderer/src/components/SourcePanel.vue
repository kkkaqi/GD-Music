<script setup>
import { computed, onBeforeUnmount, ref } from 'vue';
import { S, SOURCES, persist } from '../store';
import { sourceHealth, sourceOrder } from '../source-health';
import WebsiteVerification from './WebsiteVerification.vue';

const refresh = ref(0);
const timer = setInterval(() => refresh.value++, 1000);
onBeforeUnmount(() => clearInterval(timer));

const all = computed(() => sourceOrder(S.sourceOrder));
const channels = [{ key: 'search', title: '搜索' }, { key: 'play', title: '播放' }];
const rows = computed(() => {
  const now = refresh.value;
  return all.value.map(id => ({
    id, name: SOURCES.find(s => s.value === id).label.split('（')[0],
    status: channels.map(c => sourceHealth.status(id, c.key)),
  }));
});
function move(index, offset) {
  const list = [...all.value];
  list.splice(index + offset, 0, ...list.splice(index, 1));
  S.sourceOrder = list;
  persist();
}
function reset() {
  S.sourceOrder = [];
  persist();
}
</script>

<template>
  <section class="sources">
    <WebsiteVerification />
    <div class="source-head">
      <div>
        <h2>自动换源</h2>
        <p>先用你选的音源。{{ S.sourceOrder.length ? '失败后按以下顺序尝试。' : '失败后优先尝试近期播放成功、响应快的音源。' }}</p>
      </div>
      <button class="btn ghost" :disabled="!S.sourceOrder.length" @click="reset">
        {{ S.sourceOrder.length ? '恢复智能排序' : '智能排序中' }}
      </button>
    </div>
    <div class="source-line headings">
      <span>平台</span><span v-for="c in channels" :key="c.key">{{ c.title }}</span><span>调整顺序</span>
    </div>
    <div v-for="(row, index) in rows" :key="row.id" class="source-line">
      <strong><small>{{ String(index + 1).padStart(2, '0') }}</small>{{ row.name }}</strong>
      <span v-for="(item, i) in row.status" :key="channels[i].key" class="signal" :data-state="item.state">
        {{ item.state }}<small v-if="item.remaining">{{ item.remaining }} 秒</small><small v-else-if="item.ms != null">{{ item.ms }} ms</small>
      </span>
      <span class="arrows">
        <button :disabled="!index" :aria-label="'上移' + row.name" @click="move(index,-1)">↑</button>
        <button :disabled="index === rows.length - 1" :aria-label="'下移' + row.name" @click="move(index,1)">↓</button>
      </span>
    </div>
    <p>状态来自最近 15 分钟内的实际使用。限流或连续失败时暂停自动尝试，倒计时结束后再参加换源。</p>
  </section>
</template>

<style scoped>
.sources { margin: 0 auto; max-width: 940px; }
.source-head { display: flex; align-items: center; gap: 16px; justify-content: space-between; margin-bottom: 18px; }
h2 { font-size: 19px; margin: 0; }
p { color: var(--txt-2); line-height: 1.7; margin: 6px 0 0; font-size: 13px; }
.source-line { display: grid; grid-template-columns: 1.3fr 1fr 1fr 78px; align-items: center; gap: 8px; padding: 9px 12px; border-top: 1px solid var(--line); }
.source-line:hover { background: var(--panel); }
.headings { font-size: 12px; color: var(--txt-3); }
strong { font-size: 13px; font-weight: 550; }
small { color: var(--txt-3); font-weight: 400; font-size: 11px; font-variant-numeric: tabular-nums; }
strong small { margin-right: 14px; }
.signal { font-size: 12px; color: #a95c23; }
.signal::before { content: ''; display: inline-block; width: 6px; height: 6px; border-radius: 50%; margin: 0 6px 2px 0; background: currentColor; }
.signal small { margin-left: 7px; }
.signal[data-state="正常"] { color: #157959; }
.signal[data-state="未检测"] { color: var(--txt-3); }
.arrows { display: flex; gap: 8px; }
.arrows button { border-radius: 8px; height: 28px; width: 31px; font-size: 16px; background: var(--panel); }
.arrows button:hover:enabled { background: var(--accent-soft); color: var(--accent-2); }
button:disabled { opacity: .46; cursor: default; }
</style>
