<script setup lang="ts">
// 작은 SVG 아이콘. 글자 기호(✓ ✕ ▲ ⚠)는 글꼴마다 모양·크기가 달라 SVG 로 그린다.
// 색은 글자 색(currentColor)을 따르고, 크기는 글자 크기(1em)를 따른다. 꾸밈용이라 읽지 않음.
export type IconName = 'check' | 'x' | 'minus' | 'alert' | 'dot'

defineProps<{ name: IconName }>()
</script>

<template>
  <svg
    class="icon"
    viewBox="0 0 16 16"
    width="1em"
    height="1em"
    fill="none"
    stroke="currentColor"
    stroke-width="2"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
    focusable="false"
  >
    <path v-if="name === 'check'" d="M3 8.5l3.2 3L13 4.5" />
    <path v-else-if="name === 'x'" d="M4 4l8 8M12 4l-8 8" />
    <path v-else-if="name === 'minus'" d="M4 8h8" />
    <template v-else-if="name === 'alert'">
      <path d="M8 2.2L14.5 13.5h-13z" stroke-width="1.6" />
      <path d="M8 6.5v3" stroke-width="1.6" />
      <circle cx="8" cy="11.4" r="0.4" fill="currentColor" stroke-width="1" />
    </template>
    <circle v-else cx="8" cy="8" r="3.5" fill="currentColor" stroke="none" />
  </svg>
</template>

<style scoped>
.icon {
  display: inline-block;
  flex-shrink: 0;
  vertical-align: -0.125em;
}
</style>
