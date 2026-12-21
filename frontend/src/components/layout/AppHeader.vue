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
.top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 0.625rem 1rem;
  border-bottom: 1px solid #dde1e6;
  background: #fff;
}
.left {
  display: flex;
  align-items: center;
  gap: 1.5rem;
}
h1 {
  margin: 0;
  font-size: 1.125rem;
}
nav {
  display: flex;
  gap: 0.25rem;
}
.link {
  padding: 0.25rem 0.625rem;
  border-radius: 6px;
  color: #495057;
  font-size: 0.875rem;
  text-decoration: none;
}
.link:hover {
  background: #f1f3f5;
}
.link.active {
  background: #e3ebfb;
  color: #1c4fb8;
}
</style>
