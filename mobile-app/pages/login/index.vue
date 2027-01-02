<script setup>
import { computed, ref, watch } from 'vue'
import { onShow, onUnload } from '@dcloudio/uni-app'
import {
  createDemoChallenge,
  demoEmail,
  getDemoSession,
  isValidEmail,
  normalizeEmail,
  saveDemoSession,
} from '../../services/demo-auth.js'

const email = ref('')
const code = ref('')
const challenge = ref(null)
const now = ref(Date.now())
const emailError = ref('')
const codeError = ref('')
const submitError = ref('')
const submitting = ref(false)
let clockTimer

const address = computed(() => normalizeEmail(email.value))
const currentChallenge = computed(() => challenge.value?.email === address.value ? challenge.value : null)
const resendSeconds = computed(() => Math.max(0, Math.ceil(((currentChallenge.value?.retryAt ?? 0) - now.value) / 1000)))
const codeAvailable = computed(() => currentChallenge.value && currentChallenge.value.expiresAt > now.value)

watch(address, () => {
  emailError.value = ''
  codeError.value = ''
  submitError.value = ''
  code.value = ''
})

watch(code, () => {
  codeError.value = ''
  submitError.value = ''
})

function updateClock() {
  now.value = Date.now()
  if (challenge.value && now.value >= challenge.value.expiresAt) {
    clearInterval(clockTimer)
    clockTimer = undefined
  }
}

function validateEmail() {
  if (isValidEmail(address.value)) return true
  emailError.value = address.value ? '请输入有效的邮箱地址' : '请填写邮箱地址'
  return false
}

function sendCode() {
  if (submitting.value || !validateEmail()) return
  if (currentChallenge.value && currentChallenge.value.retryAt > Date.now()) return
  challenge.value = createDemoChallenge(address.value)
  code.value = ''
  codeError.value = ''
  submitError.value = ''
  updateClock()
  clearInterval(clockTimer)
  clockTimer = setInterval(updateClock, 1000)
}

function goHome() {
  if (submitting.value) return
  submitting.value = true
  uni.reLaunch({
    url: '/pages/index/index',
    fail: () => {
      submitting.value = false
      submitError.value = '暂时无法打开首页，请重试'
    },
  })
}

function login() {
  if (submitting.value || !validateEmail()) return
  const active = currentChallenge.value
  if (!active) {
    codeError.value = '请先获取验证码'
    return
  }
  if (active.expiresAt <= Date.now()) {
    codeError.value = '验证码已过期，请重新获取'
    return
  }
  if (!/^\d{6}$/.test(code.value.trim())) {
    codeError.value = '请输入 6 位数字验证码'
    return
  }
  if (code.value.trim() !== active.code) {
    codeError.value = '验证码不正确，请检查后重试'
    return
  }
  try {
    saveDemoSession(address.value)
  } catch {
    submitError.value = '暂时无法保存登录状态，请重试'
    return
  }
  goHome()
}

onShow(() => {
  updateClock()
  if (getDemoSession()) goHome()
})
onUnload(() => clearInterval(clockTimer))
</script>

<template>
  <view class="login-screen">
    <view class="login-panel">
      <view class="app-icon" aria-hidden="true"><view class="arrow" /></view>

      <view class="login-intro">
        <text class="login-title" role="heading" aria-level="1">欢迎登录长安出行</text>
        <text class="login-subtitle">乘客和司机共用一个邮箱账号</text>
      </view>

      <view class="login-form">
        <view class="input-row">
          <input v-model="email" class="login-input email-input" :class="{ 'input-error': emailError }"
            aria-label="邮箱地址" :aria-invalid="!!emailError" placeholder="请输入邮箱地址"
            placeholder-class="login-placeholder" type="text" inputmode="email" maxlength="254"
            :disabled="submitting" />
        </view>
        <text v-if="emailError" class="field-error" role="alert">{{ emailError }}</text>

        <view class="input-row">
          <input v-model="code" class="login-input code-input" :class="{ 'input-error': codeError }"
            aria-label="验证码" :aria-invalid="!!codeError" placeholder="6 位验证码"
            placeholder-class="login-placeholder" type="number" maxlength="6" confirm-type="go"
            :disabled="submitting" @confirm="login" />
          <button class="send-code" :disabled="resendSeconds > 0 || submitting" @click="sendCode">
            {{ resendSeconds ? resendSeconds + ' 秒后重发' : '获取验证码' }}
          </button>
        </view>
        <text v-if="codeError" class="field-error" role="alert">{{ codeError }}</text>

        <view v-if="codeAvailable" class="demo-code" role="status">
          <text>本次演示验证码</text>
          <text class="demo-digits" selectable>{{ currentChallenge.code }}</text>
        </view>

        <button class="login-submit" :loading="submitting" :disabled="submitting" @click="login">
          {{ submitting ? '正在进入' : '登录' }}
        </button>
        <text v-if="submitError" class="field-error" role="alert">{{ submitError }}</text>
        <view class="login-demo">
          <button class="demo-fill" :disabled="submitting" @click="email = demoEmail">填入示例邮箱</button>
          <text class="login-note">演示验证码会显示在本页</text>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.login-screen {
  min-height: 100vh;
  padding: calc(var(--status-bar-height, 0px) + 8vh) 28px 36px;
  box-sizing: border-box;
  background: linear-gradient(165deg, #fff2e6, #fff 32%);
  color: #1b1b1d;
  font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", sans-serif;
}
.login-panel { max-width: 420px; margin: auto; }
.app-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 62px;
  height: 62px;
  border-radius: 16px;
  background: var(--ride-logo);
  box-shadow: inset 0 1px 1px #ffffff50;
}
.arrow {
  width: 40px;
  height: 40px;
  background: white;
  clip-path: polygon(3% 42%, 97% 3%, 58% 97%, 46% 54%);
}
.login-intro { margin: 28px 0 36px; }
.login-title { display: block; font-size: clamp(25px, 7.6vw, 32px); line-height: 1.3; font-weight: 700; }
.login-subtitle { display: block; margin-top: 10px; color: #707177; font-size: 15px; }
.input-row { display: flex; align-items: center; min-height: 66px; border-bottom: 1px solid #e6e6e8; }
.input-row:focus-within { border-color: #ff6916; }
.login-input { flex: 1; min-width: 0; height: 48px; padding: 0; font-size: 18px; border: 0; background: none; color: inherit; }
.login-placeholder, .login-input::placeholder { color: #88898e; font-size: 17px; }
.login-screen button { margin: 0; padding: 0; background: transparent; font-family: inherit; border: 0; line-height: 1.4; }
.login-screen button::after { border: 0; }
.login-screen button:active { opacity: .75; }
.login-screen .demo-fill, .login-screen .send-code { flex: none; min-height: 44px; padding-left: 8px; font-size: 14px; color: #606166; }
.login-screen .send-code { color: #c94800; font-size: 15px; font-weight: 550; padding: 0 0 0 15px; position: relative; }
.send-code::before { content: ''; position: absolute; left: 0; top: 12px; height: 20px; width: 1px; background: #e2e2e4; }
.login-screen button[disabled] { opacity: .55; }
.field-error { display: block; color: #b52623; font-size: 13px; margin-top: 8px; }
.demo-code { display: flex; justify-content: space-between; align-items: center; background: #fff5ed; color: #9d3900; margin-top: 14px; padding: 12px; border-radius: 10px; font-size: 14px; }
.demo-digits { font-weight: 700; font-size: 17px; letter-spacing: 2px; }
.login-screen .login-submit { margin-top: 34px; width: 100%; height: 52px; background: var(--ride-action); color: #fff; font-size: 18px; font-weight: 600; border-radius: 27px; }
.login-demo { display: flex; flex-direction: column; align-items: center; margin-top: 12px; }
.login-screen .demo-fill { padding: 0 12px; color: #48494f; }
.login-note { color: #76767d; font-size: 13px; }
@media (max-width: 360px) {
  .login-screen { padding-inline: 22px; }
  .login-screen .send-code { font-size: 14px; }
}
@media (max-height: 680px) {
  .login-intro { margin: 20px 0 16px; }
  .login-screen .login-submit { margin-top: 24px; }
}
</style>
