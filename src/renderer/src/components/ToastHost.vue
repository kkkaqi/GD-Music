<script setup>
import { toasts, topToast } from '../ui';
import Icon from './Icon.vue';
</script>

<template>
  <div class="toasts top" role="status" aria-atomic="true">
    <div v-if="topToast" :key="topToast.id" class="toast top-toast" :class="topToast.kind">
      <Icon :name="topToast.kind === 'ok' ? 'check' : 'info'" />
      {{ topToast.msg }}
    </div>
  </div>
  <div class="toasts">
    <TransitionGroup name="toast">
      <div v-for="t in toasts" :key="t.id" class="toast in" :class="t.kind">{{ t.msg }}</div>
    </TransitionGroup>
  </div>
</template>
