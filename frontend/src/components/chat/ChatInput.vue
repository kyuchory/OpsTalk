<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'

/** 서버 제한 (06 6장: text 2000자 초과면 400) */
const MAX_LENGTH = 2000

const props = defineProps<{ disabled: boolean }>()
const emit = defineEmits<{ send: [text: string] }>()

const text = ref('')
const input = ref<HTMLTextAreaElement | null>(null)

const canSend = computed(() => !props.disabled && text.value.trim() !== '')

function onSend() {
  if (!canSend.value) {
    return
  }
  emit('send', text.value)
  text.value = ''
}

/** Enter = 보내기, Shift+Enter = 줄바꿈. 한글 조합 중 Enter 는 조합 확정이라 보내지 않음 */
function onKeydown(event: KeyboardEvent) {
  if (event.key !== 'Enter' || event.shiftKey || event.isComposing || event.keyCode === 229) {
    return
  }
  event.preventDefault()
  onSend()
}

// 답변이 끝나면 바로 다음 질문을 칠 수 있게
watch(
  () => props.disabled,
  async (disabled) => {
    if (!disabled) {
      await nextTick()
      input.value?.focus()
    }
  },
)

/** 예시 질문 버튼 등에서 넣기 */
function fill(value: string) {
  text.value = value
  input.value?.focus()
}

defineExpose({ fill })
</script>

<template>
  <form class="input" @submit.prevent="onSend">
    <textarea
      ref="input"
      v-model="text"
      rows="2"
      :maxlength="MAX_LENGTH"
      placeholder="예: A-100 재고 몇 개야?  (Enter 보내기 · Shift+Enter 줄바꿈)"
      autofocus
      @keydown="onKeydown"
    ></textarea>
    <button type="submit" :disabled="!canSend">{{ disabled ? '답변 중…' : '보내기' }}</button>
  </form>
</template>

<style scoped>
.input {
  max-width: 52rem;
  margin: 0 auto;
  width: 100%;
  box-sizing: border-box;
  padding: var(--space-3) var(--space-4) var(--space-4);
  display: flex;
  gap: var(--space-2);
  align-items: flex-end;
}
textarea {
  flex: 1;
  resize: none;
  padding: var(--space-2-5) var(--space-3);
  border: 1px solid var(--color-border-input);
  border-radius: var(--radius-md);
  font: inherit;
  line-height: 1.5;
}
textarea:focus {
  outline: 2px solid var(--color-focus);
  outline-offset: -1px;
}
button {
  padding: var(--space-2-5) var(--space-4);
  border: none;
  border-radius: var(--radius-md);
  background: var(--color-primary);
  color: var(--color-on-primary);
  font-size: var(--text-lg);
  cursor: pointer;
  white-space: nowrap;
}
button:disabled {
  background: var(--color-primary-disabled);
  cursor: default;
}
</style>
