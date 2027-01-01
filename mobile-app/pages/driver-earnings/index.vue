<script setup>
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { getDemoSession } from '../../services/demo-auth.js'
import { driverTripUrl, getDemoDriverEarnings } from '../../services/demo-booking.js'

const earnings = ref(null)
const error = ref('')
const statusLabels = { paid: '已收款', unpaid: '待收款', refunded: '已退款' }

function refresh() {
  try {
    earnings.value = getDemoDriverEarnings()
    error.value = ''
  } catch (failure) {
    earnings.value = null
    error.value = failure?.message || '收入记录暂时无法加载，请重试。'
  }
}
function money(cents) { return (Number(cents || 0) / 100).toFixed(2) }
function dateLabel(value) {
  if (!value) return '时间待更新'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '时间待更新'
  const pad = (number) => String(number).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}
function openTrip(order) {
  if (!order) return
  uni.navigateTo({ url: driverTripUrl(order), fail: () => uni.showToast({ title: '暂时无法打开行程', icon: 'none' }) })
}
function goBack() {
  uni.navigateBack({ fail: () => uni.switchTab({ url: '/pages/index/index' }) })
}
onShow(() => {
  const session = getDemoSession()
  if (!session) { uni.reLaunch({ url: '/pages/login/index' }); return }
  if (session.activeRole !== 'driver') { uni.switchTab({ url: '/pages/index/index' }); return }
  refresh()
})
</script>

<template>
  <view class="earnings-page">
    <view class="page-header">
      <view class="header-inner"><button class="back-button" aria-label="返回" @click="goBack">‹</button><text class="page-title" role="heading" aria-level="1">收入记录</text><view class="header-spacer" /></view>
    </view>
    <view class="content">
      <view v-if="error" class="state-card error-state">
        <text class="state-title">收入记录暂时不可用</text><text class="state-copy">{{ error }}</text>
        <button class="primary retry-button" @click="refresh">重新加载</button>
      </view>
      <template v-else-if="earnings">
        <view class="summary-card">
          <text class="summary-title">行程收入</text>
          <view class="summary-grid">
            <view class="summary-item"><text class="summary-label">已收款</text><text class="summary-value"><text class="currency">¥</text>{{ money(earnings.receivedCents) }}</text></view>
            <view class="summary-item pending-total"><text class="summary-label">待收款</text><text class="summary-value"><text class="currency">¥</text>{{ money(earnings.pendingCents) }}</text></view>
          </view>
          <text class="summary-note">待收款为已完成行程中乘客尚未支付的金额</text>
        </view>
        <view class="section-heading"><text class="section-title">收入明细</text><text class="section-caption">最近记录</text></view>
        <view v-if="earnings.entries.length" class="entry-list">
          <button v-for="entry in earnings.entries" :key="entry.order.id" class="entry-card" @click="openTrip(entry.order)">
            <view class="entry-top"><text class="entry-kind">{{ entry.order.vehicleLabel || (entry.order.mode === 'pool' ? '拼车' : '独享') }}</text><text class="entry-status" :class="'status-' + entry.status">{{ statusLabels[entry.status] }}</text></view>
            <view class="route"><view class="route-row"><view class="point start" /><text>{{ entry.order.pickup }}</text></view><view class="route-row"><view class="point end" /><text>{{ entry.order.place?.name }}</text></view></view>
            <view class="entry-bottom"><view class="entry-meta"><text class="entry-date">{{ dateLabel(entry.postedAt) }}</text><text class="entry-hint">查看行程 ›</text></view><text class="entry-amount" :class="{ 'amount-refunded': entry.status === 'refunded' }">¥{{ money(entry.amountCents) }}</text></view>
          </button>
        </view>
        <view v-else class="state-card empty-state"><view class="empty-icon">¥</view><text class="state-title">暂无收入记录</text><text class="state-copy">完成接送行程后，收入明细会显示在这里。</text><button class="primary empty-button" @click="goBack">返回</button></view>
      </template>
    </view>
  </view>
</template>

<style scoped>
.earnings-page { min-height: 100vh; color: var(--ride-ink); background: var(--ride-background); font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Microsoft YaHei', sans-serif; }
.earnings-page, .earnings-page view, .earnings-page button { box-sizing: border-box; }
.earnings-page button { margin: 0; border: 0; font-family: inherit; line-height: 1.3; }
.earnings-page button::after { border: 0; }
.earnings-page button:focus-visible { outline: 2px solid var(--ride-primary); outline-offset: 2px; }
.page-header { padding-top: var(--status-bar-height, 0px); background: var(--ride-surface); border-bottom: 1px solid var(--ride-line); }
.header-inner { max-width: 540px; min-height: 58px; margin: 0 auto; display: flex; align-items: center; justify-content: space-between; padding: 0 12px; }
.back-button,.header-spacer { width: 40px; flex: none; }
.back-button { height: 40px; display: flex; align-items: center; justify-content: center; background: transparent; color: var(--ride-ink); font-size: 32px; }
.page-title { font-size: 18px; font-weight: 700; }
.content { max-width: 540px; margin: 0 auto; padding: 18px 16px calc(24px + env(safe-area-inset-bottom, 0px)); }
.summary-card { padding: 20px; border-radius: 17px; color: #fff; background: var(--ride-dark); box-shadow: 0 8px 22px rgba(29,29,31, .12); }
.summary-title { font-size: 14px; font-weight: 700; }
.summary-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin-top: 19px; }
.summary-item { min-width: 0; }
.pending-total { padding-left: 18px; border-left: 1px solid rgba(255,255,255,.25); }
.summary-label,.summary-value,.summary-note { display: block; }
.summary-label { color: #dcdce0; font-size: 12px; }
.summary-value { margin-top: 6px; font-size: 25px; font-weight: 700; overflow-wrap: anywhere; font-variant-numeric: tabular-nums; }
.currency { margin-right: 2px; font-size: 14px; }
.summary-note { margin-top: 17px; color: #dcdce0; font-size: 11px; line-height: 1.5; }
.section-heading { display: flex; justify-content: space-between; align-items: center; margin: 24px 2px 11px; }
.section-title { font-size: 18px; font-weight: 700; }
.section-caption { color: var(--ride-muted); font-size: 12px; }
.entry-list { display: grid; gap: 11px; }
.entry-card { width: 100%; display: block; padding: 16px; border: 1px solid var(--ride-line) !important; border-radius: 15px; background: var(--ride-surface); color: var(--ride-ink); text-align: left; box-shadow: 0 7px 20px rgba(29,29,31,.04); }
.entry-top,.entry-bottom { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.entry-kind { font-size: 14px; font-weight: 700; }
.entry-status { padding: 5px 8px; border-radius: 6px; background: #edf5f2; color: #45856b; font-size: 11px; }
.status-unpaid { background: #fff5e5; color: #a97429; }
.status-refunded { background: #f0f2f6; color: var(--ride-muted); }
.route { display: flex; flex-direction: column; gap: 10px; margin: 15px 0; }
.route-row { display: flex; align-items: baseline; gap: 9px; font-size: 13px; line-height: 1.4; overflow-wrap: anywhere; }
.point { width: 8px; height: 8px; flex: none; }
.start { border: 2px solid var(--ride-primary); border-radius: 50%; }
.end { border-radius: 2px; background: var(--ride-ink); }
.entry-bottom { padding-top: 12px; border-top: 1px solid var(--ride-line); }
.entry-meta { min-width: 0; }
.entry-date,.entry-hint { display: block; color: var(--ride-muted); font-size: 11px; }
.entry-hint { margin-top: 5px; color: var(--ride-primary-strong); }
.entry-amount { flex: none; color: var(--ride-primary-strong); font-size: 19px; font-weight: 700; font-variant-numeric: tabular-nums; }
.amount-refunded { color: var(--ride-muted); }
.state-card { display: flex; flex-direction: column; align-items: center; padding: 30px 18px; border: 1px solid var(--ride-line); border-radius: 15px; background: var(--ride-surface); text-align: center; }
.state-title { font-size: 15px; font-weight: 700; }
.state-copy { margin-top: 8px; color: var(--ride-muted); font-size: 12px; line-height: 1.5; }
.empty-icon { width: 44px; height: 44px; display: flex; align-items: center; justify-content: center; margin-bottom: 13px; border-radius: 50%; color: var(--ride-primary-strong); background: var(--ride-soft); font-size: 22px; font-weight: 700; }
.earnings-page .primary { min-height: 43px; display: flex; align-items: center; justify-content: center; padding: 8px 20px; border-radius: 10px; color: #fff; background: var(--ride-primary); font-size: 13px; font-weight: 700; }
.earnings-page .empty-button,.earnings-page .retry-button { min-width: 108px; margin-top: 16px; }
.summary-card, .entry-card { border-radius: var(--ride-radius); }
.summary-value { font-weight: 650; }
.earnings-page .primary { border-radius: 26px; }
.entry-status { border-radius: 14px; }
@media (max-width: 350px) { .content { padding-left: 12px; padding-right: 12px; }
.summary-card { padding: 17px; }
.summary-value { font-size: 22px; }
.pending-total { padding-left: 12px; }
.entry-card { padding: 14px; } }
</style>
