<script setup>
import { ref, onMounted, onBeforeUnmount, watch } from 'vue';
import TitleBar from './components/TitleBar.vue';
import Sidebar from './components/Sidebar.vue';
import DiscoverView from './components/DiscoverView.vue';
import SearchView from './components/SearchView.vue';
import CollectionView from './components/CollectionView.vue';
import SettingsView from './components/SettingsView.vue';
import LocalView from './components/LocalView.vue';
import PlayerBar from './components/PlayerBar.vue';
import NowPlaying from './components/NowPlaying.vue';
import QueuePanel from './components/QueuePanel.vue';
import ContextMenu from './components/ContextMenu.vue';
import ModalHost from './components/ModalHost.vue';
import ToastHost from './components/ToastHost.vue';
import WindowFrame from './components/WindowFrame.vue';

import { S, ui, loadState, goDiscover, currentTrack, coverUrl, saveNow } from './store';
import { player, audio, togglePlay, next, prev, nudge, setVolume } from './player';
import { menu, modal, closeMenu, resolveModal, focusSearchEl, toast } from './ui';
import { Api } from './api';
import { initDesktopLyrics } from './desktop-lyrics-sync';
import { checkRelease } from './release-check';
let updateTimer;
let stopDesktopLyrics;
let stopBeforeQuit;
let stopVerificationNotice;

const contentEl = ref(null);

watch(
  () => ui.view,
  () => {
    if (contentEl.value) contentEl.value.scrollTop = 0;
  }
);

watch(
  () => player.playing,
  (v) => document.body.classList.toggle('playing', !!v),
  { immediate: true }
);

function onKey(e) {
  const tag = (e.target.tagName || '').toUpperCase();
  if (tag === 'OPTION' || (tag === 'SELECT' && e.target.matches(':open'))) return;
  const typing =
    tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || e.target.isContentEditable;

  if (e.key === 'Escape') {
    if (modal.open) {
      resolveModal(modal.input ? null : 'cancel');
      return;
    }
    if (menu.open) return closeMenu();
    if (ui.npOpen) {
      ui.npOpen = false;
      return;
    }
    if (ui.queueOpen) {
      ui.queueOpen = false;
      return;
    }
    return;
  }
  if (typing) return;

  const controlOnly = e.ctrlKey && !e.altKey && !e.shiftKey && !e.metaKey;
  if (controlOnly && (e.key === 'ArrowRight' || e.key === 'End')) {
    e.preventDefault();
    next();
  } else if (controlOnly && (e.key === 'ArrowLeft' || e.key === 'Home')) {
    e.preventDefault();
    prev({ restartCurrent: false });
  } else if (e.code === 'Space') {
    e.preventDefault();
    togglePlay();
  } else if (e.key === 'ArrowRight') {
    e.preventDefault();
    nudge(5);
  } else if (e.key === 'ArrowLeft') {
    e.preventDefault();
    nudge(-5);
  } else if (e.key === 'ArrowUp') {
    e.preventDefault();
    setVolume(S.volume + 0.05);
  } else if (e.key === 'ArrowDown') {
    e.preventDefault();
    setVolume(S.volume - 0.05);
  } else if (e.key === '/') {
    e.preventDefault();
    focusSearchEl();
  }
}

function onDocClick(e) {
  if (menu.open && !e.target.closest('.context-menu')) closeMenu();
}

function onCtx(e) {
  if (
    !e.target.closest('.trow') &&
    !e.target.closest('.qrow') &&
    !e.target.closest('.menu-item') &&
    !e.target.closest('input')
  ) {
    e.preventDefault();
  }
}

function onUnload() {
  if (ui.libraryLoaded) return saveNow();
}

async function boot() {
  await loadState();
  audio.volume = Math.min(Math.max(S.volume, 0), 1);
  if (S.queue.length) {
    const t = currentTrack.value;
    if (t) {
      coverUrl(t, '500', 'recommend').then((u) => {
        if (u && t === currentTrack.value) player.cover = u;
      });
    }
    player.position = S.lastTime || 0;
  }
  goDiscover();
  ui.libraryLoaded = true;
  if (!ui.libraryError && S.autoUpdate) {
    updateTimer = setTimeout(() => { if (S.autoUpdate) checkRelease(false); }, 15000);
  }
}

onMounted(() => {
  stopDesktopLyrics = initDesktopLyrics();
  stopBeforeQuit = window.bridge.app.onBeforeQuit(onUnload);
  stopVerificationNotice = window.bridge.audio.onVerificationRequired(() => {
    if (ui.view !== 'collection' || ui.collection?.type !== 'favorites') {
      toast('部分下载已暂停，请在「我喜欢的音乐」中完成 GD 官网验证', 'info', 6000);
    }
  });
  document.addEventListener('keydown', onKey);
  document.addEventListener('click', onDocClick);
  document.addEventListener('contextmenu', onCtx);
  window.addEventListener('beforeunload', onUnload);
  boot();
});

onBeforeUnmount(() => {
  clearTimeout(updateTimer);
  stopDesktopLyrics?.();
  stopBeforeQuit?.();
  stopVerificationNotice?.();
  document.removeEventListener('keydown', onKey);
  document.removeEventListener('click', onDocClick);
  document.removeEventListener('contextmenu', onCtx);
  window.removeEventListener('beforeunload', onUnload);
});
</script>

<template>
  <div class="app">
    <TitleBar />
    <div class="body">
      <Sidebar />
      <main ref="contentEl" class="content">
        <p v-if="ui.libraryError" role="alert" class="library-error">{{ ui.libraryError }}</p>
        <DiscoverView v-if="ui.view === 'discover'" />
        <SearchView v-else-if="ui.view === 'search'" />
        <LocalView v-else-if="ui.view === 'collection' && ui.collection?.type === 'local'" />
        <CollectionView v-else-if="ui.view === 'collection'" />
        <SettingsView v-else-if="ui.view === 'settings'" />
      </main>
    </div>
    <PlayerBar />
  </div>

  <NowPlaying />
  <QueuePanel />
  <ContextMenu />
  <ModalHost />
  <ToastHost />
  <WindowFrame />
</template>

<style scoped>
.library-error { margin: 12px 24px; padding: 10px 14px; border-radius: 10px; background: #fff1d7; color: #7a470f; }
</style>
