<template>
  <div class="login-shell">
    <section class="login-brand">
      <div class="brand-row">
        <div class="brand-mark">易</div>
        <span class="brand-name">易宸支付</span>
      </div>

      <div class="pitch">
        <h1>让每一笔交易<br />都清晰可查</h1>
        <p>统一的支付流水、退款进度与日终对账视图。</p>
        <ul class="features">
          <li><span class="tick">✓</span>实时支付与退款状态</li>
          <li><span class="tick">✓</span>按商户隔离的数据视图</li>
          <li><span class="tick">✓</span>日终对账与差错工单追踪</li>
        </ul>
      </div>

      <div class="brand-footer">© 2026 Yichen Pay · 商户控制台</div>
    </section>

    <section class="login-main">
      <div class="login-box">
        <h2>登录控制台</h2>
        <p class="sub">使用平台管理员或商户账号继续</p>

        <el-form label-position="top" @submit.prevent="handleSubmit">
          <el-form-item label="用户名">
            <el-input
              v-model="form.username"
              size="large"
              autocomplete="username"
              placeholder="请输入用户名"
              :prefix-icon="User"
              @keyup.enter="handleSubmit"
            />
          </el-form-item>
          <el-form-item label="密码">
            <el-input
              v-model="form.password"
              size="large"
              type="password"
              show-password
              autocomplete="current-password"
              placeholder="请输入密码"
              :prefix-icon="Lock"
              @keyup.enter="handleSubmit"
            />
          </el-form-item>
          <el-alert
            v-if="error"
            :title="error"
            type="error"
            :closable="false"
            show-icon
            class="error"
          />
          <el-button
            type="primary"
            size="large"
            native-type="submit"
            :loading="loading"
            class="submit"
          >
            登录
          </el-button>
        </el-form>

        <p class="hint">账号由平台管理员开通，忘记密码请联系管理员重置。</p>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Lock, User } from '@element-plus/icons-vue'

import { errorMessage } from '@/api/http'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const form = reactive({ username: '', password: '' })
const loading = ref(false)
const error = ref('')

async function handleSubmit(): Promise<void> {
  if (loading.value) {
    return
  }
  error.value = ''
  const username = form.username.trim()
  if (!username || !form.password) {
    error.value = '请输入用户名和密码'
    return
  }
  loading.value = true
  try {
    await auth.login(username, form.password)
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/payments'
    await router.replace(redirect)
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-shell {
  display: flex;
  height: 100vh;
  background: #f8fafc;
}

.login-brand {
  position: relative;
  display: flex;
  flex: 1.05;
  flex-direction: column;
  justify-content: space-between;
  padding: 56px 64px;
  overflow: hidden;
  color: #fff;
  background: radial-gradient(circle at 20% 0%, #1e3a8a 0%, #0b1729 55%, #070f1c 100%);
}

.login-brand::after {
  position: absolute;
  right: -120px;
  bottom: -160px;
  width: 520px;
  height: 520px;
  content: '';
  background: radial-gradient(circle, rgba(59, 130, 246, 0.22) 0%, transparent 65%);
}

.brand-row {
  display: flex;
  gap: 12px;
  align-items: center;
  z-index: 1;
}

.brand-mark {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 38px;
  height: 38px;
  font-size: 18px;
  font-weight: 700;
  background: linear-gradient(135deg, #3b82f6 0%, #1d4ed8 100%);
  border-radius: 10px;
  box-shadow: 0 6px 18px rgba(37, 99, 235, 0.4);
}

.brand-name {
  font-size: 17px;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.pitch {
  z-index: 1;
  max-width: 460px;
}

.pitch h1 {
  margin: 0 0 18px;
  font-size: 40px;
  font-weight: 700;
  line-height: 1.25;
  letter-spacing: -0.01em;
}

.pitch p {
  margin: 0 0 28px;
  font-size: 15px;
  color: #94a3b8;
}

.features {
  padding: 0;
  margin: 0;
  list-style: none;
}

.features li {
  display: flex;
  gap: 10px;
  align-items: center;
  margin-bottom: 14px;
  font-size: 14px;
  color: #cbd5e1;
}

.tick {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  font-size: 11px;
  color: #93c5fd;
  background: rgba(37, 99, 235, 0.2);
  border-radius: 50%;
}

.brand-footer {
  z-index: 1;
  font-size: 12px;
  color: #475569;
}

.login-main {
  display: flex;
  flex: 1;
  align-items: center;
  justify-content: center;
  padding: 40px;
}

.login-box {
  width: 100%;
  max-width: 380px;
}

.login-box h2 {
  margin: 0 0 8px;
  font-size: 26px;
  font-weight: 650;
  letter-spacing: -0.01em;
}

.login-box .sub {
  margin: 0 0 30px;
  font-size: 13.5px;
  color: var(--text-muted);
}

.error {
  margin-bottom: 16px;
}

.submit {
  width: 100%;
  height: 42px;
  margin-top: 8px;
  font-weight: 600;
}

.hint {
  margin-top: 22px;
  font-size: 12px;
  color: var(--text-faint);
  text-align: center;
}

@media (max-width: 900px) {
  .login-brand {
    display: none;
  }
}
</style>
