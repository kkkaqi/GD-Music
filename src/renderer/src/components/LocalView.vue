<script setup>
import { onMounted, ref, shallowRef, computed, watch } from 'vue';
import { Api } from '../api';
import { toast, confirmModal } from '../ui';
import { setQueue } from '../player';
import TrackList from './TrackList.vue';
import Icon from './Icon.vue';

const tracks = shallowRef([]);
const scanning = ref(false);
const term = ref('');
const limit = ref(120);
const matches = computed(() => {
  const q = term.value.trim().toLowerCase();
  return q ? tracks.value.filter(t => [t.name, ...t.artist].join(' ').toLowerCase().includes(q)) : tracks.value;
});
watch(term, () => { limit.value = 120; });
onMounted(async () => {
  try { tracks.value = await Api.library.local(); }
  catch (err) { toast(err.message, 'err'); }
});

async function scan() {
  scanning.value = true;
  try {
    const result = await Api.library.scan();
    if (!result) return;
    tracks.value = result.tracks;
    term.value = '';
    toast('新增 ' + result.added + ' 首' + (result.skipped ? '，跳过 ' + result.skipped + ' 个不可读项目' : ''), 'ok');
  } catch (err) { toast(err.message, 'err'); }
  finally { scanning.value = false; }
}
async function forget(track) {
  if (!await confirmModal({ title: '移出本地音乐', text: '将《' + track.name + '》移出索引。原文件保留，引用此文件的歌单需重新导入后才能播放。', okText: '移出' })) return;
  try { tracks.value = await Api.library.forget(track.id); }
  catch (err) { toast(err.message, 'err'); }
}
</script>

<template>
  <section class="view local-view">
    <h1>本地音乐 <small>{{ tracks.length }} 首</small></h1>
    <p>选择文件夹后会扫描子目录。音乐留在原处，重新扫描可添加新文件。</p>
    <div class="local-actions">
      <button class="btn primary" :disabled="scanning" @click="scan">
        <Icon name="folder" />{{ scanning ? '正在扫描…' : '扫描文件夹' }}
      </button>
      <button class="btn ghost" :disabled="!matches.length" @click="setQueue(matches)"><Icon name="play" />播放全部</button>
      <input type="search" v-model="term" placeholder="搜索本地音乐" aria-label="在本地搜索歌曲或歌手" />
    </div>
    <TrackList :tracks="matches.slice(0, limit)" removable :empty-text="term ? '未找到匹配的本地音乐' : '尚未导入音乐'"
      @play="index => setQueue(matches, index)" @remove="forget" />
    <button v-if="matches.length > limit" class="btn ghost" @click="limit += 120">显示更多</button>
  </section>
</template>

<style scoped>
.local-view h1 { margin: 8px 0; font-size: 26px; }
.local-view small, p { color: var(--txt-3); font-size: 13px; font-weight: 400; }
.local-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; margin: 24px 0; }
.local-actions input { padding: 10px 14px; border-radius: 20px; background: var(--bg-2); border: 1px solid var(--line); color: var(--txt); margin-left: auto; }
</style>
