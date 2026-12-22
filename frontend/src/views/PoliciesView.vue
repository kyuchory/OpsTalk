<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import * as policyApi from '@/api/policies'
import type { ApiError, PolicyDocument } from '@/api/types'
import AppHeader from '@/components/layout/AppHeader.vue'
import PolicyList from '@/components/policy/PolicyList.vue'
import { newId } from '@/utils/id'
import StatusNote from '@/components/common/StatusNote.vue'

// 정책 문서 (10 문서 1장): 목록·편집, 저장하면 서버가 다시 적재(임베딩) → AI 정책 검색에 바로 반영
// 고른 문서는 주소(?doc=)에 둬 새로고침해도 유지

/** 서버 검증과 같게 (06 6장) */
const DOC_ID = /^[a-z0-9-]{1,50}$/
const TITLE_MAX = 200
const CONTENT_MAX = 20_000

const route = useRoute()
const router = useRouter()

const docs = ref<PolicyDocument[]>([])
/** 편집 중인 문서. isNew 면 docId 를 입력받음 */
const draft = reactive({ docId: '', title: '', contentMd: '', isNew: false })
/** 마지막으로 불러오거나 저장한 값 (바뀐 게 있는지 비교) */
const saved = ref({ title: '', contentMd: '' })
const meta = ref<PolicyDocument | null>(null)
const open = ref(false)
const loading = ref(false)
const saving = ref(false)
const error = ref<string | null>(null)
const notice = ref<string | null>(null)

const dirty = computed(
  () =>
    open.value && (draft.title !== saved.value.title || draft.contentMd !== saved.value.contentMd),
)

const invalid = computed(() => {
  if (draft.isNew && !DOC_ID.test(draft.docId)) {
    return '문서 ID 는 소문자·숫자·하이픈 1~50자입니다. (예: policy-06)'
  }
  if (!draft.title.trim()) return '제목을 입력해 주세요.'
  if (draft.title.length > TITLE_MAX) return `제목은 ${TITLE_MAX}자까지입니다.`
  if (!draft.contentMd.trim()) return '본문을 입력해 주세요.'
  if (draft.contentMd.length > CONTENT_MAX)
    return `본문은 ${CONTENT_MAX.toLocaleString()}자까지입니다.`
  return null
})

const KST = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  dateStyle: 'short',
  timeStyle: 'short',
})

async function loadList() {
  try {
    docs.value = await policyApi.listPolicies()
  } catch (e) {
    error.value = (e as ApiError).message
  }
}

let seq = 0
async function openDoc(docId: string) {
  const current = ++seq
  loading.value = true
  error.value = null
  notice.value = null
  try {
    const doc = await policyApi.getPolicy(docId)
    if (current !== seq) return
    Object.assign(draft, {
      docId: doc.docId,
      title: doc.title,
      contentMd: doc.contentMd ?? '',
      isNew: false,
    })
    saved.value = { title: draft.title, contentMd: draft.contentMd }
    meta.value = doc
    open.value = true
  } catch (e) {
    if (current !== seq) return
    error.value = (e as ApiError).message
    open.value = false
  } finally {
    if (current === seq) loading.value = false
  }
}

function startNew() {
  seq++
  const used = new Set(docs.value.map((d) => d.docId))
  let n = docs.value.length + 1
  while (used.has(`policy-${String(n).padStart(2, '0')}`)) n++
  Object.assign(draft, {
    docId: `policy-${String(n).padStart(2, '0')}`,
    title: '',
    contentMd: '# 제목\n\n## 1. 항목\n\n내용\n',
    isNew: true,
  })
  saved.value = { title: '', contentMd: draft.contentMd }
  meta.value = null
  open.value = true
  error.value = null
  notice.value = null
}

/** 저장하지 않은 내용이 있으면 물어봄 */
function confirmLeave() {
  return !dirty.value || window.confirm('저장하지 않은 내용이 있습니다. 버리고 이동할까요?')
}

// 주소(?doc=) → 문서 열기
watch(
  () => route.query.doc,
  (doc) => {
    if (typeof doc === 'string' && doc) {
      if (!(open.value && !draft.isNew && draft.docId === doc)) void openDoc(doc)
    } else if (!draft.isNew) {
      open.value = false
    }
  },
  { immediate: true },
)

function onSelect(docId: string) {
  if (docId === draft.docId && open.value && !draft.isNew) return
  if (!confirmLeave()) return
  saved.value = { title: draft.title, contentMd: draft.contentMd } // 물어본 뒤엔 다시 묻지 않게
  void router.push({ query: { doc: docId } })
}

function onCreate() {
  if (!confirmLeave()) return
  startNew()
  if (route.query.doc) void router.push({ query: {} })
}

async function onSave() {
  if (invalid.value || saving.value) return
  if (draft.isNew && docs.value.some((d) => d.docId === draft.docId)) {
    if (!window.confirm(`${draft.docId} 문서가 이미 있습니다. 덮어쓸까요?`)) return
  }
  saving.value = true
  error.value = null
  notice.value = null
  try {
    const result = await policyApi.savePolicy(
      draft.docId,
      { title: draft.title.trim(), contentMd: draft.contentMd },
      newId(),
    )
    saved.value = { title: draft.title, contentMd: draft.contentMd }
    meta.value = result
    notice.value = `저장했습니다. 조각 ${result.chunkCount}개로 다시 적재해 AI 정책 검색에 반영됐습니다.`
    const wasNew = draft.isNew
    draft.isNew = false
    await loadList()
    if (wasNew) void router.replace({ query: { doc: result.docId } })
  } catch (e) {
    const err = e as ApiError
    error.value =
      err.code === 'LLM_UNAVAILABLE'
        ? '임베딩(OpenAI) 호출에 실패해 저장하지 못했습니다. 기존 문서는 그대로입니다. 잠시 후 다시 시도해 주세요.'
        : err.message
  } finally {
    saving.value = false
  }
}

async function onDelete() {
  if (draft.isNew || saving.value) return
  if (!window.confirm(`"${draft.title}" 문서를 삭제할까요? AI 정책 검색에서도 빠집니다.`)) return
  saving.value = true
  error.value = null
  try {
    await policyApi.deletePolicy(draft.docId)
    open.value = false
    saved.value = { title: draft.title, contentMd: draft.contentMd }
    notice.value = `${draft.docId} 문서를 삭제했습니다.`
    await loadList()
    void router.replace({ query: {} })
  } catch (e) {
    error.value = (e as ApiError).message
  } finally {
    saving.value = false
  }
}

function onCancel() {
  if (draft.isNew) {
    open.value = false
    draft.isNew = false
    return
  }
  draft.title = saved.value.title
  draft.contentMd = saved.value.contentMd
}

// 저장 안 하고 다른 화면·새로고침·탭 닫기
onBeforeRouteLeave(() => confirmLeave())
const onBeforeUnload = (event: BeforeUnloadEvent) => {
  if (dirty.value) event.preventDefault()
}
onMounted(() => {
  void loadList()
  window.addEventListener('beforeunload', onBeforeUnload)
})
onBeforeUnmount(() => window.removeEventListener('beforeunload', onBeforeUnload))
</script>

<template>
  <div class="page">
    <AppHeader />
    <div class="body">
      <PolicyList
        class="side"
        :docs="docs"
        :selected-id="open ? draft.docId : null"
        @select="onSelect"
        @create="onCreate"
      />

      <main id="main" tabindex="-1" class="editor">
        <StatusNote v-if="error" kind="error">{{ error }}</StatusNote>
        <p v-if="notice" class="notice" role="status">{{ notice }}</p>

        <StatusNote v-if="loading" kind="loading">문서를 불러오는 중…</StatusNote>
        <section v-else-if="!open" class="empty">
          <h2>정책 문서</h2>
          <p class="muted">
            AI 가 답할 때 참고하는 처리 기준입니다. 왼쪽에서 문서를 고르거나 새 문서를 만드세요.
          </p>
          <p class="muted">
            <code>## </code> 제목 단위로 나눠 검색하므로, 항목마다 <code>## 번호. 제목</code> 을
            붙이면 답변의 출처가 정확해집니다.
          </p>
        </section>
        <form v-else class="form" @submit.prevent="onSave">
          <div class="row">
            <label class="id">
              문서 ID
              <input v-model.trim="draft.docId" :readonly="!draft.isNew" :disabled="saving" />
            </label>
            <label class="title">
              제목
              <input v-model="draft.title" :maxlength="TITLE_MAX" :disabled="saving" />
            </label>
          </div>
          <label class="content">
            <span>
              본문 (마크다운)
              <small
                >{{ draft.contentMd.length.toLocaleString() }} /
                {{ CONTENT_MAX.toLocaleString() }}자</small
              >
            </span>
            <textarea
              v-model="draft.contentMd"
              :maxlength="CONTENT_MAX"
              :disabled="saving"
              spellcheck="false"
            ></textarea>
          </label>

          <div class="actions">
            <span class="meta">
              <template v-if="meta">
                조각 {{ meta.chunkCount }}개 · 마지막 저장
                {{ KST.format(new Date(meta.updatedAt)) }}
              </template>
              <template v-else>새 문서</template>
              <strong v-if="dirty" class="dirty"> · 저장 안 됨</strong>
            </span>
            <span v-if="invalid && dirty" class="invalid">{{ invalid }}</span>
            <button
              v-if="!draft.isNew"
              type="button"
              class="danger"
              :disabled="saving"
              @click="onDelete"
            >
              삭제
            </button>
            <button
              type="button"
              class="plain"
              :disabled="saving || (!dirty && !draft.isNew)"
              @click="onCancel"
            >
              {{ draft.isNew ? '취소' : '되돌리기' }}
            </button>
            <button type="submit" :disabled="saving || !!invalid || (!dirty && !draft.isNew)">
              {{ saving ? '저장·적재 중…' : '저장' }}
            </button>
          </div>
        </form>
      </main>
    </div>
  </div>
</template>

<style scoped>
.page {
  height: 100dvh;
  display: flex;
  flex-direction: column;
  font-family: var(--font-sans);
  color: var(--color-text);
}
.body {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 16rem 1fr;
}
.side {
  border-right: 1px solid var(--color-border);
  background: var(--color-surface-subtle);
}
.editor {
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: var(--space-4) var(--space-5);
  background: var(--color-bg);
}
.empty h2 {
  margin: 0 0 var(--space-2);
  font-size: var(--text-xl);
}
.muted {
  margin: 0 0 var(--space-2);
  color: var(--color-text-muted);
  font-size: var(--text-md);
}
code {
  padding: 0 var(--space-1);
  background: var(--color-surface-hover);
  border-radius: var(--radius-sm);
}
.form {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}
.row {
  display: flex;
  gap: var(--space-3);
}
label {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  font-size: var(--text-sm);
  color: var(--color-text-secondary);
}
.id {
  width: 12rem;
}
.title {
  flex: 1;
}
input,
textarea {
  padding: var(--space-2) var(--space-2-5);
  border: 1px solid var(--color-border-input);
  border-radius: var(--radius-md);
  font: inherit;
  font-size: var(--text-lg);
  color: var(--color-text);
  background: var(--color-surface);
}
input[readonly] {
  background: var(--color-surface-muted);
  color: var(--color-text-muted);
}
.content {
  flex: 1;
  min-height: 0;
}
.content span {
  display: flex;
  justify-content: space-between;
}
textarea {
  flex: 1;
  min-height: 16rem;
  resize: none;
  font-family: var(--font-mono);
  font-size: var(--text-md);
  line-height: 1.6;
}
.actions {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}
.meta {
  flex: 1;
  color: var(--color-text-muted);
  font-size: var(--text-sm);
}
.dirty {
  color: var(--color-warning-text);
}
.invalid {
  color: var(--color-danger-text);
  font-size: var(--text-sm);
}
button {
  padding: var(--space-2) var(--space-4);
  border: none;
  border-radius: var(--radius-md);
  background: var(--color-primary);
  color: var(--color-on-primary);
  font-size: var(--text-md);
  cursor: pointer;
}
button.plain {
  border: 1px solid var(--color-border-strong);
  background: var(--color-surface);
  color: var(--color-text);
}
button.danger {
  border: 1px solid var(--color-danger-border);
  background: var(--color-surface);
  color: var(--color-danger-text);
}
button:disabled {
  opacity: 0.5;
  cursor: default;
}
.notice {
  margin: 0;
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-md);
  font-size: var(--text-md);
}
.notice {
  background: var(--color-success-soft);
  color: var(--color-success-text);
}

/* 좁은 화면: 문서 목록을 줄임 */
@media (max-width: 1024px) {
  .body {
    grid-template-columns: 12rem 1fr;
  }
}
</style>
