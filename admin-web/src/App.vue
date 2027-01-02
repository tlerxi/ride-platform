<script setup>
import { computed, defineAsyncComponent, onMounted, onUnmounted, ref, watch } from 'vue'
import { isDemo } from './api/http.js'
import { canAccess, restoreSession, session, signOut } from './auth/session.js'
import LoginView from './views/LoginView.vue'
import DiagnosticsView from './views/DiagnosticsView.vue'

const pages = import.meta.glob(['./views/FleetView.vue', './views/OrdersView.vue', './views/OperationsView.vue'])
const routes = [
  { path: '/', name: '服务诊断', component: DiagnosticsView },
  ...[
    ['/fleet', '司机与车辆', 'admin:fleet', 'FleetView'],
    ['/orders', '订单与账务', 'admin:orders', 'OrdersView'],
    ['/operations', '运营配置与审计', 'admin:operations', 'OperationsView'],
  ].flatMap(([path, name, permission, view]) => {
    const load = pages['./views/' + view + '.vue']
    return load ? [{ path, name, permission, component: defineAsyncComponent(load) }] : []
  }),
]

const locationHash = ref('/')
const initializing = ref(true)
const logoutMessage = ref('')
const currentPath = computed(() => locationHash.value.split('?')[0])
const currentRoute = computed(() => routes.find((route) => route.path === currentPath.value))
const menu = computed(() => routes.filter((route) => canAccess(session.value, route.permission)))
const allowed = computed(() => currentRoute.value && canAccess(session.value, currentRoute.value.permission))

function readHash() {
  locationHash.value = window.location.hash.slice(1) || '/'
}

function navigate(path) {
  window.location.hash = path
  readHash()
}

watch([initializing, session, currentPath], () => {
  if (initializing.value) return
  if (!session.value && currentPath.value !== '/login') {
    const query = new URLSearchParams({ next: currentPath.value })
    navigate('/login?' + query)
  }
  if (session.value && currentPath.value === '/login') {
    const requested = new URLSearchParams(locationHash.value.split('?')[1]).get('next')
    navigate(menu.value.find((route) => route.path === requested)?.path || '/')
  }
})

async function logout() {
  logoutMessage.value = ''
  try {
    await signOut()
  } catch {
    logoutMessage.value = '已清除本地会话。服务端退出请求未成功，请检查连接。'
  }
}

onMounted(async () => {
  readHash()
  window.addEventListener('hashchange', readHash)
  await restoreSession()
  initializing.value = false
})

onUnmounted(() => window.removeEventListener('hashchange', readHash))
</script>

<template>
  <main v-if="initializing" class="center-screen" aria-live="polite">正在检查会话…</main>
  <LoginView v-else-if="!session" :notice="logoutMessage" @signed-in="logoutMessage = ''" />
  <div v-else class="admin-layout">
    <header class="topbar">
      <a href="#/" class="site-brand">
        <span class="brand-mark" aria-hidden="true"></span>
        <span>长安出行 · 运营后台</span>
      </a>
      <div class="topbar-account">
        <span class="account-avatar" aria-hidden="true">{{ session.profile.displayName?.slice(0, 1) || '管' }}</span>
        <span>{{ session.profile.displayName || session.profile.email }}</span>
        <button class="btn secondary" type="button" @click="logout">退出登录</button>
      </div>
    </header>
    <aside class="sidebar">
      <nav class="primary-nav" aria-label="后台导航">
        <a
          v-for="route in menu"
          :key="route.path"
          :href="'#' + route.path"
          :aria-current="route.path === currentPath ? 'page' : undefined"
        >
          <svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path v-if="route.path === '/'" d="M2 12h5l3-8 4 16 3-8h5"/>
            <path v-else-if="route.path === '/fleet'" d="M3 16v-5l2-6h14l2 6v5H3Zm0-5h18M5 16v3m14-3v3M6 13.5h2m8 0h2"/>
            <path v-else-if="route.path === '/orders'" d="M5 3h14v18l-4-2-3 2-3-2-4 2V3Zm4 5h6m-6 4h6"/>
            <path v-else d="M3 7h4m5 0h9M3 17h9m5 0h4M7 7a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0m5 10a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0"/>
          </svg>
          {{ route.name }}
        </a>
      </nav>
      <div v-if="isDemo" class="demo-mode">本地演示模式</div>
    </aside>
    <main class="workspace">
      <Suspense v-if="allowed">
        <component :is="currentRoute.component" :key="currentRoute.path" />
        <template #fallback><p class="notice" role="status">正在加载页面…</p></template>
      </Suspense>
      <section v-else class="panel">
        <h1>{{ currentRoute ? '无权访问此页面' : '页面不存在' }}</h1>
        <a class="btn secondary" href="#/">返回服务诊断</a>
      </section>
    </main>
  </div>
</template>
