<script setup>
import { computed, ref } from 'vue'
import { onLoad, onShow, onHide, onUnload } from '@dcloudio/uni-app'
import { getDemoSession } from '../../services/demo-auth.js'
import { defaultPickupId, getPassengerOrder, cancelPassengerOrder, bookingConfirmUrl } from '../../services/demo-booking.js'

const orderId = ref('')
const order = ref(null)
const error = ref('')
const busy = ref(false)
let timer = null
let visible = false

const status = computed(() => order.value?.status || '')
const waitingForPool = computed(() => status.value === 'waiting' && order.value?.mode === 'pool')
const ended = computed(() => ['completed', 'cancelled'].includes(status.value))
const canCancel = computed(() => ['waiting', 'accepted', 'arrived'].includes(status.value))
const illustrated = computed(() => order.value?.place?.id && (!order.value.pickupId || order.value.pickupId === defaultPickupId))
const mapImage = computed(() => illustrated.value ? `/static/demo/${order.value.place.id}.webp` : '/static/demo/xian-overview.webp')
const statusCopy = computed(() => {
  switch (status.value) {
    case 'waiting': return order.value?.mode === 'pool'
      ? { title: '正在等待拼车', hint: '正在为你寻找顺路的行程，请耐心等待。', step: 0 }
      : { title: '正在呼叫司机', hint: '正在为你寻找附近的司机，请耐心等待。', step: 0 }
    case 'accepted': return { title: '司机已接单', hint: '司机正在前往上车点，请留意行程状态。', step: 1 }
    case 'arrived': return { title: '司机已到达', hint: '请前往上车点，确认车辆后上车。', step: 1 }
    case 'in_trip': return { title: '行程进行中', hint: '祝你一路顺利，行程结束后可查看账单。', step: 2 }
    case 'completed': return { title: '行程已结束', hint: '查看行程详情和账单。', step: 3 }
    case 'cancelled': return { title: '行程已取消', hint: '可在行程详情中查看订单信息。', step: 0 }
    default: return { title: '行程状态更新中', hint: '请稍后查看最新状态。', step: 0 }
  }
})
const steps = ['等待接单', '司机接驾', '行程中', '已到达']

function stopRefresh() {
  if (timer) clearInterval(timer)
  timer = null
}
function refresh() {
  try {
    const next = getPassengerOrder(orderId.value)
    if (!next) {
      order.value = null
      error.value = '找不到该行程，或当前账号无权查看。'
      stopRefresh()
      return
    }
    order.value = next
    error.value = ''
    if (ended.value) {
      stopRefresh()
      uni.redirectTo({ url: '/pages/trip-detail/index?orderId=' + encodeURIComponent(orderId.value) })
    }
  } catch (e) {
    order.value = null
    error.value = e?.message || '行程暂时无法加载，请重试。'
    stopRefresh()
  }
}
function startRefresh() {
  stopRefresh()
  if (visible && order.value && !ended.value) timer = setInterval(refresh, 3000)
}
function retry() { refresh(); startRefresh() }
function goBack() {
  const pages = getCurrentPages()
  const previous = pages[pages.length - 2]?.route || ''
  if (pages.length > 1 && !['pages/ride-address/index', 'pages/ride-confirm/index', 'pages/trip-active/index'].includes(previous)) uni.navigateBack()
  else uni.switchTab({ url: '/pages/index/index' })
}
function openDetail() {
  uni.navigateTo({ url: '/pages/trip-detail/index?orderId=' + encodeURIComponent(orderId.value), fail: () => uni.showToast({ title: '暂时无法打开行程详情', icon: 'none' }) })
}
function continueWaiting() {
  uni.switchTab({ url: '/pages/index/index' })
}
function confirmSolo() {
  if (status.value !== 'waiting' || order.value?.mode !== 'pool' || !order.value?.pickupId || !order.value?.place?.id) return
  uni.navigateTo({ url: bookingConfirmUrl({ pickupId: order.value.pickupId, destinationId: order.value.place.id, mode: 'solo', replaceOrderId: String(order.value.id) }) })
}
function cancelTrip() {
  if (busy.value || !canCancel.value) return
  uni.showModal({
    title: '取消行程',
    content: '确定取消本次行程吗？',
    confirmText: '确认取消',
    confirmColor: '#f75b0b',
    success: (result) => {
      if (!result.confirm) return
      busy.value = true
      try {
        cancelPassengerOrder(orderId.value)
        refresh()
      } catch (e) {
        refresh()
        uni.showToast({ title: e?.message || '取消失败，请重试', icon: 'none' })
      } finally { busy.value = false }
    },
  })
}
onLoad((query) => { orderId.value = String(query?.orderId || '') })
onShow(() => {
  visible = true
  const session = getDemoSession()
  if (!session) { uni.reLaunch({ url: '/pages/login/index' }); return }
  if (session.activeRole !== 'passenger') {
    uni.showToast({ title: '请切换至乘客身份', icon: 'none' })
    uni.switchTab({ url: '/pages/index/index' })
    return
  }
  refresh()
  startRefresh()
})
onHide(() => { visible = false; stopRefresh() })
onUnload(() => { visible = false; stopRefresh() })
</script>

<template>
  <view class="page">
    <view class="topbar">
      <button class="back" aria-label="返回" @click="goBack"><text>‹</text></button>
      <text class="top-title">我的行程</text><view class="top-spacer" />
    </view>
    <view v-if="error" class="empty">
      <text class="empty-title">暂时无法查看行程</text><text class="empty-copy">{{ error }}</text>
      <button class="primary" @click="retry">重新加载</button><button class="plain" @click="goBack">返回首页</button>
    </view>
    <template v-else-if="order">
      <view class="map" role="img" :aria-label="illustrated ? '行程路线示意图' : '城市地图示意图'">
        <image class="map-image" :src="mapImage" mode="scaleToFill" />
        <view v-if="illustrated" class="marker start" />
        <view v-if="illustrated" class="marker end" :style="{ left: order.place.x + '%', top: order.place.y + '%' }" />
        <view class="map-caption">{{ illustrated ? '路线示意' : '地图示意' }}</view>
      </view>
      <view class="sheet">
        <view class="eyebrow"><view class="pulse" />{{ ended ? '行程状态' : '当前行程' }}</view>
        <view class="status-heading"><text class="title">{{ statusCopy.title }}</text><text class="mode">{{ order.vehicleLabel || (order.mode === 'pool' ? '拼车' : '独享') }}</text></view>
        <text class="hint">{{ statusCopy.hint }}</text>
        <view v-if="status !== 'cancelled'" class="progress" aria-label="行程进度">
          <view v-for="(step, index) in steps" :key="step" class="progress-step" :class="{ reached: index <= statusCopy.step }">
            <view class="step-line" /><view class="step-dot" /><text>{{ step }}</text>
          </view>
        </view>
        <view class="route-card">
          <view class="route-track"><view class="route-start" /><view class="route-line" /><view class="route-end" /></view>
          <view class="route-places"><view class="route-row"><text class="place-label">上车</text><text class="place-name">{{ order.pickup }}</text></view><view class="route-row"><text class="place-label">目的地</text><text class="place-name">{{ order.place?.name }}</text></view></view>
        </view>
        <view class="meta"><text>预估车费</text><text class="amount">¥{{ order.price }}</text><text v-if="order.distance" class="distance">约 {{ order.distance }} 公里</text></view>
        <template v-if="waitingForPool">
          <button class="primary solo-action" @click="confirmSolo">重新确认独享 <text>›</text></button>
          <view class="pool-actions">
            <button class="plain" @click="continueWaiting">继续等待</button>
            <button class="cancel" :disabled="busy" @click="cancelTrip">取消行程</button>
          </view>
        </template>
        <template v-else>
          <button class="primary" @click="openDetail">查看行程详情 <text>›</text></button>
          <button v-if="canCancel" class="cancel" :disabled="busy" @click="cancelTrip">取消行程</button>
        </template>
      </view>
    </template>
  </view>
</template>

<style scoped>
.page { min-height: 100vh; background: var(--ride-background); color: var(--ride-ink); font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Microsoft YaHei', sans-serif; }
.page, .page view, .page button { box-sizing: border-box; }
.page button { margin: 0; font-family: inherit; line-height: 1.35; }
.page button::after { border: 0; }
.topbar { height: calc(52px + var(--status-bar-height, 0px)); padding: var(--status-bar-height, 0px) 16px 0; display: flex; align-items: center; justify-content: space-between; background: #fff; }
.back, .top-spacer { width: 40px; height: 40px; flex: none; }
.back { padding: 0; background: var(--ride-background); border-radius: 50%; color: var(--ride-ink); font-size: 31px; line-height: 36px !important; }
.top-title { font-size: 16px; font-weight: 700; }
.map { height: clamp(180px, 29vh, 300px); position: relative; overflow: hidden; background: var(--ride-background); }
.map-image { width: 100%; height: 100%; display: block; }
.map-caption { position: absolute; left: 15px; bottom: 20px; padding: 4px 7px; border-radius: 5px; background: #ffffffdf; color: var(--ride-muted); font-size: 10px; }
.marker { position: absolute; width: 13px; height: 13px; transform: translate(-50%, -50%); background: var(--ride-primary); border: 2px solid #fff; border-radius: 50%; box-shadow: 0 0 0 1px var(--ride-primary); }
.marker.start { left: 33.75%; top: 68.09%; }.marker.end { border-radius: 4px; background: var(--ride-ink); box-shadow: 0 0 0 1px var(--ride-ink); }
.sheet { position: relative; margin-top: -14px; padding: 9px 20px calc(20px + env(safe-area-inset-bottom, 0px)); background: #fff; border-radius: 20px 20px 0 0; }
.eyebrow { display: flex; align-items: center; gap: 7px; color: var(--ride-primary-strong); font-size: 12px; font-weight: 700; }.pulse { width: 7px; height: 7px; border-radius: 50%; background: var(--ride-primary); box-shadow: 0 0 0 4px var(--ride-soft); }
.status-heading { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-top: 9px; }.title { font-size: 25px; line-height: 1.25; font-weight: 700; }.mode { flex: none; padding: 5px 9px; border-radius: 7px; color: var(--ride-primary-strong); background: var(--ride-soft); font-size: 11px; font-weight: 700; }.hint { display: block; margin-top: 7px; color: var(--ride-muted); font-size: 13px; line-height: 1.55; }
.progress { display: flex; margin: 20px 0 18px; }.progress-step { position: relative; flex: 1; display: flex; flex-direction: column; align-items: center; gap: 7px; color: #a4a4aa; font-size: 11px; white-space: nowrap; }.progress-step.reached { color: var(--ride-primary-strong); font-weight: 650; }.step-line { position: absolute; left: -50%; right: 50%; top: 4px; height: 2px; background: var(--ride-line); }.progress-step:first-child .step-line { display: none; }.progress-step.reached .step-line { background: var(--ride-primary); }.step-dot { z-index: 1; width: 10px; height: 10px; border: 2px solid #d2d2d7; border-radius: 50%; background: #fff; }.reached .step-dot { border-color: var(--ride-primary-strong); background: var(--ride-primary); }
.route-card { display: flex; gap: 12px; padding: 15px; border: 1px solid var(--ride-line); border-radius: 14px; background: var(--ride-background); }.route-track { width: 10px; display: flex; flex: none; flex-direction: column; align-items: center; padding: 6px 0; }.route-start,.route-end { width: 8px; height: 8px; flex: none; background: var(--ride-primary); border-radius: 50%; }.route-end { background: var(--ride-ink); border-radius: 2px; }.route-line { width: 1px; min-height: 25px; flex: 1; margin: 4px 0; background: #d2d2d7; }.route-places { flex: 1; min-width: 0; }.route-row { display: flex; flex-direction: column; gap: 3px; }.route-row + .route-row { margin-top: 14px; }.place-label { color: #a4a4aa; font-size: 11px; }.place-name { font-size: 14px; font-weight: 700; line-height: 1.35; }
.meta { display: flex; align-items: baseline; gap: 8px; margin: 16px 2px; color: var(--ride-muted); font-size: 12px; }.amount { color: var(--ride-ink); font-size: 20px; font-weight: 700; }.distance { margin-left: auto; }
.page button.primary { width: 100%; min-height: 48px; display: flex; justify-content: center; align-items: center; gap: 10px; border-radius: 999px; background: var(--ride-primary); color: #fff; font-size: 14px; font-weight: 700; }.primary text { font-size: 22px; font-weight: 400; }.page button.cancel,.page button.plain { display: flex; align-items: center; justify-content: center; min-height: 43px; padding: 6px 8px; width: 100%; background: transparent; color: var(--ride-muted); font-size: 13px; }.pool-actions { display: flex; gap: 8px; }.cancel[disabled] { opacity: .5; }
.empty { display: flex; flex-direction: column; gap: 14px; padding: 70px 24px; }.empty-title { font-size: 20px; font-weight: 700; }.empty-copy { color: var(--ride-muted); font-size: 13px; line-height: 1.6; }
.sheet { border-radius: 24px 24px 0 0; }
.marker.start, .route-start { background: var(--ride-start); }
.marker.end, .route-end { background: var(--ride-primary); }
.page button.primary { border-radius: 26px; background: var(--ride-action); }
.page button.cancel, .page button.plain { border-radius: 26px; }
@media (max-width: 350px) { .sheet { padding-left: 15px; padding-right: 15px; }.title { font-size: 22px; }.progress-step { font-size: 10px; } }
</style>
