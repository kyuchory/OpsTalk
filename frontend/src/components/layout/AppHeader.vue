<script setup lang="ts">
import { useRoute } from 'vue-router'
import OperatorMenu from '@/components/auth/OperatorMenu.vue'

// 상단 바: 화면 이동 + 운영자. 3단 레이아웃(fe/08)이 들어오면 그쪽으로 옮김
const LINKS = [
  { to: '/', label: '채팅', names: ['chat', 'conversation'] },
  { to: '/dashboard', label: '현황', names: ['dashboard'] },
  { to: '/policies', label: '정책 문서', names: ['policies'] },
  { to: '/simulator', label: '시뮬레이터', names: ['simulator'] },
]
const route = useRoute()
const isActive = (names: string[]) => names.includes(String(route.name))
</script>

<template>
  <a class="skip" href="#main">본문으로 건너뛰기</a>
  <header class="top">
    <div class="left">
      <h1>OpsTalk</h1>
      <nav aria-label="화면">
        <RouterLink
          v-for="link in LINKS"
          :key="link.to"
          :to="link.to"
          class="link"
          :class="{ active: isActive(link.names) }"
        >
          {{ link.label }}
        </RouterLink>
      </nav>
    </div>
    <OperatorMenu />
  </header>
</template>

<style scoped>
/* 키보드 첫 Tab 에만 보이는 건너뛰기 링크 */
.skip {
  position: absolute;
  left: var(--space-2);
  top: -3rem;
  z-index: 10;
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-primary);
  color: var(--color-on-primary);
  font-size: var(--text-md);
  text-decoration: none;
}
.skip:focus {
  top: var(--space-2);
}
.top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-2-5) var(--space-4);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-surface);
}
.left {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: var(--space-6);
}
h1 {
  margin: 0;
  font-size: var(--text-xl);
}
nav {
  display: flex;
  gap: var(--space-1);
  overflow-x: auto; /* 좁은 화면: 메뉴는 줄바꿈 대신 옆으로 밀기 */
}
.link {
  padding: var(--space-1) var(--space-2-5);
  border-radius: var(--radius-md);
  color: var(--color-text-secondary);
  font-size: var(--text-md);
  text-decoration: none;
  white-space: nowrap;
}
.link:hover {
  background: var(--color-surface-muted);
}
.link.active {
  background: var(--color-primary-soft);
  color: var(--color-primary-strong);
}
@media (max-width: 768px) {
  .left {
    gap: var(--space-3);
  }
  h1 {
    font-size: var(--text-lg);
  }
}
</style>
