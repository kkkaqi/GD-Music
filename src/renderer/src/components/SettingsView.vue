<script setup>
import { onMounted, ref, watch } from 'vue';
import { Api } from '../api';
import { toast } from '../ui';
import { S, ui, persist, showSettings, SOURCES, QUALITIES, setSearchSource } from '../store';
import { setQuality } from '../player';
import SourcePanel from './SourcePanel.vue';
import LibrarySettings from './LibrarySettings.vue';
import PlaybackSettings from './PlaybackSettings.vue';
import { checkRelease, release } from '../release-check';

const tabs = { general: '常规', sound: '播放与音效', sources: '音源管理', library: '备份与同步' };
const directory = ref('');
const version = ref('');
onMounted(() => {
  Api.app.info().then(info => { version.value = info.version; }).catch(err => toast(err.message, 'err'));
});
watch(() => ui.section, async section => {
  if (section !== 'general') return;
  try { directory.value = (await Api.audio.status()).directory; }
  catch (err) { toast(err.message, 'err'); }
}, { immediate: true });
async function changeDirectory(reset) {
  try {
    const path = await Api.audio.directory(reset);
    if (path) { directory.value = path; toast('音乐存储目录已更新', 'ok'); }
  } catch (err) { toast(err.message, 'err'); }
}
</script>

<template>
  <section class="settings view">
    <header>
      <h1>设置</h1>
      <nav aria-label="设置分类">
        <button v-for="(name,id) in tabs" :key="id" :aria-pressed="ui.section === id" @click="showSettings(id)">{{ name }}</button>
      </nav>
    </header>
    <div v-if="ui.section === 'general'" class="prefs">
      <h2>播放偏好</h2>
      <label class="pref">
        <span>搜索音源<small>优先搜索的平台，自动换源不改变此项</small></span>
        <select :value="S.source" @change="setSearchSource($event.target.value)">
          <option v-for="s in SOURCES" :key="s.value" :value="s.value">{{ s.label }}</option>
        </select>
      </label>
      <label class="pref">
        <span>首选音质<small>实际播放音质以音源返回结果为准</small></span>
        <select :value="S.quality" @change="setQuality($event.target.value)">
          <option v-for="q in QUALITIES" :key="q.value" :value="q.value">{{ q.label }} · {{ q.desc }}</option>
        </select>
      </label>
      <label class="pref">
        <span>播放顺序</span>
        <select v-model="S.mode" @change="persist()">
          <option value="order">列表循环</option><option value="single">单曲循环</option><option value="shuffle">随机播放</option>
        </select>
      </label>
      <label class="pref">
        <span>显示歌词翻译</span>
        <input type="checkbox" v-model="S.showTranslation" @change="persist()" />
      </label>
      <h2>本地音乐</h2>
      <div class="pref">
        <span>新收藏的存储目录<small>{{ directory }}</small><small>旧文件留在原目录，仍可离线播放</small></span>
        <div class="buttons">
          <button class="btn ghost" :disabled="!!ui.libraryError" @click="changeDirectory(false)">更改目录</button>
          <button class="link-btn" :disabled="!!ui.libraryError" @click="changeDirectory(true)">恢复默认</button>
        </div>
      </div>
      <label class="pref">
        <span>取消喜欢时自动删除本地音频<small>仅影响此后取消喜欢的应用内下载，保留导入和另存的原文件</small></span>
        <input type="checkbox" v-model="S.deleteOnUnlike" @change="persist()" />
      </label>
      <h2>版本更新</h2>
      <label class="pref">
        <span>自动检查更新<small>启动后每天最多查询一次 GitHub 正式版，仅提醒</small></span>
        <input type="checkbox" v-model="S.autoUpdate" @change="persist()" />
      </label>
      <div class="pref">
        <span>GD Music {{ version }}<small v-if="release.message">{{ release.message }}</small></span>
        <div class="buttons">
          <button class="btn ghost" :disabled="release.busy" @click="checkRelease(true)">{{ release.busy ? '检查中…' : '检查更新' }}</button>
          <button class="link-btn" v-if="release.url" @click="Api.app.openExternal(release.url)">查看新版</button>
        </div>
      </div>
    </div>
    <SourcePanel v-else-if="ui.section === 'sources'" />
    <PlaybackSettings v-else-if="ui.section === 'sound'" />
    <LibrarySettings v-else-if="ui.section === 'library'" />
  </section>
</template>

<style>
.settings { max-width: 940px; margin: 0 auto; padding: 8px 0 18px; }
.settings header { display: flex; align-items: center; justify-content: space-between; gap: 20px; flex-wrap: wrap; margin-bottom: 24px; }
.settings h1 { margin: 0; font-size: 26px; letter-spacing: -0.5px; }
.settings nav { padding: 4px; background: var(--bg-3); border-radius: 12px; display: flex; gap: 4px; }
.settings nav button { color: var(--txt-2); font-size: 13px; font-weight: 550; border-radius: 9px; padding: 8px 16px; }
.settings nav button[aria-pressed="true"] { background: var(--bg-2); box-shadow: 0 2px 5px var(--line); color: var(--accent-2); }
.settings .prefs, .settings .sources { background: var(--bg-2); padding: 22px 26px; border: 1px solid var(--line); border-radius: var(--r-lg); }
.prefs h2 { color: var(--txt-3); font-size: 13px; font-weight: 600; margin: 0 0 6px; }
.prefs .pref + h2 { margin-top: 24px; }
.pref { padding: 15px 0; min-height: 58px; display: flex; gap: 16px; justify-content: space-between; align-items: center; font-size: 14px; }
.pref + .pref { border-top: 1px solid var(--line); }
.pref > span { min-width: 0; overflow-wrap: anywhere; }
.pref small { display: block; color: var(--txt-3); font-size: 12px; margin-top: 5px; line-height: 1.5; }
.pref select { flex-shrink: 0; cursor: pointer; max-width: 46%; min-width: 148px; padding: 8px 10px; color: var(--txt-2); font: inherit; font-size: 13px; background: var(--bg); border: 1px solid var(--line); border-radius: var(--r-sm); }
.pref input[type="checkbox"] { width: 18px; height: 18px; margin-right: 6px; accent-color: var(--accent); }
.pref .buttons { display: flex; flex-wrap: wrap; gap: 8px; justify-content: flex-end; }
.settings .btn { flex-shrink: 0; }
.settings .btn:disabled { opacity: 0.55; }
.settings nav button:focus-visible, .pref select:focus-visible { outline: 2px solid var(--accent); }
</style>
