<script setup>
import { onMounted, ref } from 'vue';
import { Api } from '../api';
import { S, ui, saveNow, hydrate, SOURCES } from '../store';
import { clearQueue, audio, player } from '../player';
import { toast, confirmModal } from '../ui';

const backups = ref([]);
const busy = ref(false);
const groups = ref(null);
const writeBack = ref(true);
const dateLabel = value => new Date(value).toLocaleString('zh-CN', { hour12: false });

async function run(job) {
  if (busy.value) return;
  busy.value = true;
  try { await job(); }
  catch (err) { toast(err.message, 'err'); }
  finally { busy.value = false; }
}
async function refresh() { backups.value = await Api.state.backups(); }
onMounted(() => run(refresh));

async function savePending() {
  const result = await saveNow();
  if (!result?.ok) throw Error(result?.error || '保存本地资料失败');
}
function snapshot() {
  run(async () => {
    await savePending();
    await Api.state.backup();
    await refresh();
    toast('已创建本机备份', 'ok');
  });
}
function exportLibrary() {
  run(async () => {
    await savePending();
    if (await Api.library.export()) toast('已创建同步文件', 'ok');
  });
}
function synchronize() {
  run(async () => {
    await savePending();
    const draft = await Api.library.preview();
    if (!draft) return;
    const send = writeBack.value;
    if (!await confirmModal({
      title: '合并 ' + draft.name,
      text: '将新增 ' + draft.newFavorites + ' 首收藏、' + draft.newLists + ' 张歌单、' +
        (draft.added - draft.newFavorites) + ' 条歌单曲目。保留原有曲目，新增收藏沿用本机下载设置。' +
        (send ? '合并后会更新所选文件。' : '文件保持原样。'),
      okText: send ? '合并并更新文件' : '仅合并到本机',
    })) return;
    const result = await Api.library.sync({ id: draft.id, writeBack: send });
    S.favorites = result.favorites;
    S.playlists = result.playlists;
    groups.value = null;
    await refresh();
    toast('歌单已同步', 'ok');
  });
}
function checkDuplicates() {
  run(async () => {
    await savePending();
    groups.value = await Api.library.duplicates();
  });
}
function restore(row) {
  run(async () => {
    if (!await confirmModal({
      title: '恢复此备份',
      text: '将暂停播放并恢复 ' + dateLabel(row.date) + ' 的收藏、歌单和设置。当前可读资料会先备份，音频文件保留。',
      okText: '恢复',
    })) return;
    if (!ui.libraryError) await savePending();
    const saved = await Api.state.restore(row.id);
    clearQueue();
    hydrate(saved);
    groups.value = null;
    audio.volume = S.volume;
    player.position = S.lastTime;
    ui.history = [];
    ui.historyPos = -1;
    await refresh();
    toast(saved.recoveryNotice || '备份已恢复', saved.recoveryNotice ? 'info' : 'ok');
  });
}
</script>

<template>
  <div class="prefs">
    <h2>Windows 与安卓</h2>
    <div class="pref">
      <span>跨端歌单同步<small>首次在一端创建文件，另一端打开同一文件合并。回到原设备再同步一次即可接收变化。只同步在线曲目信息。</small></span>
      <div class="buttons">
        <button class="btn ghost" :disabled="busy || !!ui.libraryError" @click="exportLibrary">创建文件</button>
        <button class="btn primary" :disabled="busy || !!ui.libraryError" @click="synchronize">选择文件同步</button>
      </div>
    </div>
    <label class="pref">
      <span>合并后更新同步文件<small>关闭后只导入，不改动所选文件。同步不会删除另一端的歌曲。</small></span>
      <input v-model="writeBack" type="checkbox" :disabled="busy" />
    </label>
    <div class="pref">
      <span>重复歌曲检测<small>{{ groups ? '找到 ' + groups.length + ' 组可能重复的歌曲' : '分别检查收藏、每张歌单和本地音乐中的同名同歌手曲目，不自动删除' }}</small></span>
      <button class="btn ghost" :disabled="busy || !!ui.libraryError" @click="checkDuplicates">开始检查</button>
    </div>
    <div v-for="(group, i) in groups || []" :key="i" class="pref">
      <span>{{ group.name }} · {{ group.tracks[0].name }}
        <small v-for="(t, j) in group.tracks" :key="j">{{ t.artist?.join(' / ') }} · {{ t.source === 'local' ? '本地音乐' : SOURCES.find(s => s.value === t.source)?.label || t.source }} · {{ t.album || '未知专辑' }}</small>
      </span>
    </div>
    <h2>本机备份</h2>
    <div class="pref">
      <span>自动保留最近 16 份<small>收藏、歌单或设置变化后保存。不复制音频文件。</small></span>
      <button class="btn primary" :disabled="busy || !!ui.libraryError" @click="snapshot">立即备份</button>
    </div>
    <div v-for="row in backups" :key="row.id" class="pref">
      <span>{{ dateLabel(row.date) }}<small>{{ row.favorites }} 首收藏 · {{ row.playlists }} 张歌单</small></span>
      <button class="btn ghost" :disabled="busy" @click="restore(row)">恢复</button>
    </div>
    <p v-if="!backups.length && !busy" class="pref">暂无可用备份</p>
  </div>
</template>
