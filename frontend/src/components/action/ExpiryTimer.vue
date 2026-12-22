<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'

// 확인 카드 남은 시간 (제안 후 5분, 06 1.3 ACTION_EXPIRED). 0 이 되면 expired 를 한 번 알림
const props = defineProps<{ expiresAt: string }>()
const emit = defineEmits<{ expired: [] }>()

/** 1분 아래로 내려가면 빨간색 */
const URGENT_SECONDS = 60

const now = ref(Date.now())
const timer = setInterval(() => {
  now.value = Date.now()
}, 1000)
onUnmounted(() => clearInterval(timer))

const seconds = computed(() =>
  Math.max(0, Math.ceil((new Date(props.expiresAt).getTime() - now.value) / 1000)),
)
const label = computed(
  () => `${Math.floor(seconds.value / 60)}:${String(seconds.value % 60).padStart(2, '0')}`,
)

watch(
  seconds,
  (left) => {
    if (left === 0) {
      clearInterval(timer)
      emit('expired')
    }
  },
  { immediate: true },
)
</script>

<template>
  <span class="timer" :class="{ urgent: seconds <= URGENT_SECONDS }" role="timer">
    남은 시간 <time :datetime="expiresAt">{{ label }}</time>
  </span>
</template>

<style scoped>
.timer {
  color: var(--color-text-muted);
  font-size: var(--text-sm);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.urgent {
  color: var(--color-danger-text);
  font-weight: 600;
}
</style>
