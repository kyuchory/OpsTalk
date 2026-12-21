import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import './styles/base.css'
import router from './router'
import { onUnauthorized } from './api/http'
import { useActionsStore } from './stores/actions'
import { useAuthStore } from './stores/auth'
import { useChatStore } from './stores/chat'

const app = createApp(App).use(createPinia()).use(router)

// 쓰는 중에 세션이 만료되면(401) 로그인 화면으로. 로그인 후 보던 화면으로 돌아옴
onUnauthorized(() => {
  useAuthStore().clear()
  useChatStore().reset()
  useActionsStore().reset()
  const current = router.currentRoute.value
  if (current.name !== 'login') {
    router.push({ name: 'login', query: { redirect: current.fullPath } })
  }
})

app.mount('#app')
