<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue';
import { Api } from '../api';
import { toast } from '../ui';

const props = defineProps({ compact: Boolean });
const emit = defineEmits(['complete']);
const state = ref('unknown');
const busy = ref(false);
const description = {
  unknown: '在应用内完成一次验证，有效期内会自动沿用。浏览器中的验证不会同步到这里。',
  required: '官网需要重新验证。完成后会继续等待中的下载。',
  verifying: '请在 GD 音乐台窗口中完成验证。',
  ready: '上次访问官网成功。会话失效时会再次提醒你。',
};
let stopNotice;
async function refreshStatus() {
  if (props.compact || busy.value) return;
  try {
    const status = await Api.audio.status();
    if (!busy.value && status.website) state.value = status.website;
  } catch (err) { toast(err.message, 'err'); }
}
onMounted(() => {
  if (props.compact) return;
  refreshStatus();
  window.addEventListener('focus', refreshStatus);
  stopNotice = window.bridge.audio.onVerificationRequired(refreshStatus);
});
onBeforeUnmount(() => {
  window.removeEventListener('focus', refreshStatus);
  stopNotice?.();
});
async function verify() {
  busy.value = true;
  try {
    if (await Api.audio.verify()) {
      state.value = 'ready';
      toast('GD 官网已可访问', 'ok');
      emit('complete');
    } else {
      toast('已取消验证，可稍后继续');
    }
  } catch (err) {
    toast(err.message, 'err', 5500);
  } finally {
    busy.value = false;
    refreshStatus();
  }
}
</script>

<template>
  <button v-if="compact" class="link-btn" :disabled="busy" @click="verify">
    {{ busy ? '验证中…' : '去验证' }}
  </button>
  <div v-else class="website-check">
    <div>
      <h2>GD 音乐台</h2>
      <p role="status">{{ description[busy ? 'verifying' : state] }}</p>
    </div>
    <button class="btn ghost" :disabled="busy" @click="verify">{{ busy ? '验证中…' : '官网验证' }}</button>
  </div>
</template>

<style scoped>
.website-check { display: flex; gap: 16px; justify-content: space-between; align-items: center;
  padding-bottom: 18px; margin-bottom: 20px; border-bottom: 1px solid var(--line); }
h2 { margin: 0; font-size: 19px; }
p { color: var(--txt-2); font-size: 13px; line-height: 1.7; margin: 6px 0 0; }
</style>
