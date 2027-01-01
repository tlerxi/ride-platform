<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { isDemo } from '../api/http.js'
import { registerAdmin, sendCode, signIn } from '../auth/session.js'

defineProps({ notice: { type: String, default: '' } })
const emit = defineEmits(['signed-in'])
const mode = ref('password')
const emailInput = ref(null)
const email = ref('')
const code = ref('')
const password = ref('')
const confirmation = ref('')
const challenges = reactive(new Map())
const now = ref(Date.now())
const status = ref('')
const errorMessage = ref('')
const sending = ref(false)
const submitting = ref(false)
let timer

const inputEmail = computed(() => email.value.trim().toLowerCase())
const registering = computed(() => mode.value === 'register')
const usesCode = computed(() => mode.value !== 'password')
const purpose = computed(() => registering.value ? 'REGISTER' : 'LOGIN')
const challengeKey = computed(() => purpose.value + ':' + inputEmail.value)
const challenge = computed(() => challenges.get(challengeKey.value))
const cooldown = computed(() => Math.max(0, Math.ceil(((challenge.value?.resendAt ?? 0) - now.value) / 1000)))
const busy = computed(() => sending.value || submitting.value)

function changeMode(next) {
  if (mode.value === next) return
  mode.value = next
  code.value = ''
  password.value = ''
  confirmation.value = ''
  errorMessage.value = ''
  status.value = ''
}

async function requestCode() {
  if (busy.value || cooldown.value || !emailInput.value?.reportValidity()) return
  sending.value = true
  errorMessage.value = ''
  status.value = ''
  const key = challengeKey.value
  try {
    const response = await sendCode(inputEmail.value, purpose.value)
    now.value = Date.now()
    challenges.set(key, { ...response, resendAt: now.value + (response.retryAfterSeconds ?? 0) * 1000 })
    status.value = isDemo ? '演示验证码已生成。' : '验证码已发送，请查收邮箱。'
  } catch (error) {
    errorMessage.value = error.message
  } finally {
    sending.value = false
  }
}

async function submit() {
  if (busy.value) return
  errorMessage.value = ''
  status.value = ''
  if (usesCode.value && (!challenge.value || Date.parse(challenge.value.expiresAt) <= Date.now())) {
    errorMessage.value = '请先获取有效的邮箱验证码。'
    return
  }
  if (registering.value && password.value !== confirmation.value) {
    errorMessage.value = '两次输入的密码不一致。'
    return
  }
  submitting.value = true
  try {
    if (registering.value) {
      await registerAdmin(inputEmail.value, challenge.value.challengeId, code.value.trim(), password.value)
      challenges.delete(challengeKey.value)
      changeMode('password')
      status.value = '注册成功，请用邮箱账号和密码登录。'
      return
    }
    const credentials = usesCode.value
      ? { email: inputEmail.value, challengeId: challenge.value.challengeId, code: code.value.trim() }
      : { email: inputEmail.value, password: password.value }
    await signIn(credentials)
    emit('signed-in')
  } catch (error) {
    errorMessage.value = error.message
  } finally {
    submitting.value = false
  }
}

function fillDemo(address) {
  email.value = address
  if (usesCode.value) code.value = '246810'
  else password.value = 'RideDemo123!'
  errorMessage.value = ''
  status.value = ''
}

onMounted(() => { timer = setInterval(() => { now.value = Date.now() }, 1000) })
onUnmounted(() => clearInterval(timer))
</script>

<template>
  <div class="login-screen">
    <header class="login-header">
      <strong>长安出行</strong><span>运营后台</span>
    </header>
    <main class="login-box">
      <div class="login-content">
        <section>
          <div class="app-icon" aria-hidden="true">
            <span class="arrow"></span>
          </div>
          <h1>{{ registering ? '管理员注册' : '管理员登录' }}</h1>
          <p v-if="registering" class="muted">验证邮箱并设置登录密码。</p>
          <div v-if="!registering" class="login-methods" role="group" aria-label="登录方式">
            <button type="button" class="btn" :aria-pressed="mode === 'password'" :disabled="busy"
              @click="changeMode('password')">密码登录</button>
            <button type="button" class="btn" :aria-pressed="mode === 'code'" :disabled="busy"
              @click="changeMode('code')">验证码登录</button>
          </div>
          <p v-if="notice" class="notice error" role="alert">{{ notice }}</p>
          <form class="login-form" @submit.prevent="submit">
            <label class="field">
              <input ref="emailInput" v-model="email" type="email" :autocomplete="registering ? 'email' : 'username'"
                placeholder=" " :readonly="busy" required>
              <span class="input-label">邮箱地址</span>
            </label>
            <div v-if="usesCode" class="code-row">
              <label class="field">
                <input v-model="code" type="text" inputmode="numeric" autocomplete="one-time-code"
                  maxlength="12" placeholder=" " :readonly="submitting" required>
                <span class="input-label">验证码</span>
              </label>
              <button
                class="btn secondary"
                type="button"
                :disabled="busy || cooldown > 0"
                @click="requestCode"
              >{{ sending ? '发送中…' : cooldown > 0 ? cooldown + ' 秒后重发' : '获取验证码' }}</button>
            </div>
            <label v-if="mode !== 'code'" class="field">
              <input v-model="password" type="password" :autocomplete="registering ? 'new-password' : 'current-password'"
                :minlength="registering ? 8 : undefined" maxlength="128" placeholder=" " :readonly="submitting" required>
              <span class="input-label">{{ registering ? '设置密码' : '密码' }}</span>
              <span v-if="registering" class="muted password-hint">至少 8 个字符</span>
            </label>
            <label v-if="registering" class="field">
              <input v-model="confirmation" type="password" autocomplete="new-password"
                maxlength="128" placeholder=" " :readonly="submitting" required>
              <span class="input-label">确认密码</span>
            </label>
            <p v-if="errorMessage" class="notice error" role="alert">{{ errorMessage }}</p>
            <p v-else-if="status" class="notice success" role="status">{{ status }}</p>
            <button type="submit" class="btn primary login-submit" :disabled="busy">
              {{ submitting ? '提交中…' : registering ? '注册' : '登录' }}
            </button>
          </form>
          <p class="login-switch">
            {{ registering ? '已有账号？' : '首次使用？' }}
            <button type="button" class="login-link" :disabled="busy" @click="changeMode(registering ? 'password' : 'register')">
              {{ registering ? '返回登录' : '注册管理员' }}
            </button>
          </p>
        </section>
        <div v-if="isDemo" class="login-demo">
          <p><strong>本地演示</strong> · {{ usesCode ? '验证码' : '密码' }} <code>{{ usesCode ? '246810' : 'RideDemo123!' }}</code></p>
          <div class="actions">
            <button v-if="registering" type="button" class="btn secondary" :disabled="busy"
              @click="fillDemo('register@demo.test')">填入演示注册邮箱</button>
            <template v-else>
              <button type="button" class="btn secondary" :disabled="busy" @click="fillDemo('admin@demo.test')">运营管理员</button>
              <button type="button" class="btn secondary" :disabled="busy" @click="fillDemo('fleet@demo.test')">车队管理员</button>
            </template>
          </div>
        </div>
      </div>
    </main>
  </div>
</template>

<style scoped>
.login-screen {
  --text: #1d1d1f;
  --muted: #67676c;
  --accent: #0066cc;
  --accent-hover: #0071e3;
  --control-border: #d2d2d7;
  --border: #e5e5e9;
  color: var(--text);
  background: #f5f5f7;
  font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", sans-serif;
}
.login-header { display: flex; align-items: center; padding: 0 5%; height: 56px; background: #fff; border-bottom: 1px solid var(--border); }
.login-header strong { font-size: 19px; letter-spacing: -.03em; }
.login-header span { padding-left: 16px; margin-left: 16px; border-left: 1px solid var(--control-border); color: #55555a; font-size: 14px; }
.login-box { padding: 32px 16px; }
.login-content { width: min(100%, 456px); }
.login-content > section {
  background: white;
  padding: 44px clamp(22px, 5vw, 48px) 34px;
  border: none;
  border-radius: 24px;
  box-shadow: 0 8px 30px #17172909, 0 1px 4px #17172906;
}
.app-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 62px;
  height: 62px;
  border-radius: 16px;
  background: linear-gradient(150deg, #ff9639, #ff5900 75%);
  box-shadow: inset 0 1px 1px #ffffff50;
}
.arrow {
  width: 40px;
  height: 40px;
  background: white;
  clip-path: polygon(3% 42%, 97% 3%, 58% 97%, 46% 54%);
}
.app-icon { margin: 0 auto 20px; }
.login-box h1 { text-align: center; font-size: 28px; font-weight: 650; margin-bottom: 28px; }
.login-box .muted { text-align: center; }
.login-methods { gap: 0; border: 0; background: #efeff2; border-radius: 10px; }
.login-methods .btn { min-height: 34px; font-size: 14px; border: 0; border-radius: 8px; color: var(--muted); }
.login-methods .btn[aria-pressed=true] { color: var(--text); box-shadow: 0 1px 4px #19191c26; }
.login-form { gap: 12px; margin-top: 20px; }
.login-form .field { position: relative; min-width: 0; }
.login-form input, .login-form .code-row .btn { min-height: 56px; border-radius: 12px; }
.login-form input { padding: 21px 15px 5px; font-size: 16px; }
.login-form input:focus { outline: 2px solid #0071e3; outline-offset: -2px; }
.input-label {
  position: absolute;
  top: 16px;
  left: 16px;
  font-size: 16px;
  font-weight: 400;
  color: #707077;
  transform-origin: left top;
  transition: transform .16s ease;
  pointer-events: none;
}
input:focus + .input-label, input:not(:placeholder-shown) + .input-label { transform: translateY(-10px) scale(.75); }
.login-form .password-hint { text-align: left; }
.login-form .code-row .btn { padding-inline: 10px; color: var(--accent); }
.login-form .login-submit { min-height: 48px; border-radius: 24px; }
.login-form .login-submit { margin-top: 10px; font-size: 16px; background: #1d1d1f; color: white; border: none; }
.login-form .login-submit:hover:not(:disabled) { background: #37373b; }
.login-switch { justify-content: center; gap: 0; margin-top: 14px; }
.login-demo { text-align: center; margin-top: 24px; padding: 0; border: none; font-size: 13px; }
.login-demo .actions { justify-content: center; }
.login-demo .btn { font-size: 13px; background: transparent; color: var(--accent); padding: 0 8px; min-height: 30px; border: 0; font-weight: 400; }
@media (max-width: 500px) {
  .login-screen { background: white; }
  .login-box { align-items: start; }
  .login-content > section { padding: 0 6px; box-shadow: none; }
}
</style>
