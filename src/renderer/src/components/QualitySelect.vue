<script setup>
import { S, QUALITIES } from '../store';
import { setQuality } from '../player';
</script>

<template>
  <select :value="S.quality" @change="setQuality($event.target.value)">
    <option v-for="quality in QUALITIES" :key="quality.value" :value="quality.value">
      {{ quality.label }}<span class="quality-separator"> · </span><span class="quality-format">{{ quality.desc }}</span>
    </option>
  </select>
</template>

<style scoped>
/* 收起时沿用完整的音质名称，展开后让格式与码率对齐。 */
option .quality-separator { display: none; }
option .quality-format {
  margin-left: auto;
  color: var(--txt-3);
  font-size: 11.5px;
  font-weight: 550;
  font-variant-numeric: tabular-nums;
}
option:checked .quality-format { color: inherit; }
</style>
