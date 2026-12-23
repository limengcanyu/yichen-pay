<template>
  <div class="shell">
    <aside class="sidebar">
      <div class="brand">
        <div class="brand-mark">易</div>
        <div class="brand-text">
          <span class="brand-name">易宸支付</span>
          <span class="brand-sub">MERCHANT CONSOLE</span>
        </div>
      </div>

      <nav class="nav">
        <div class="nav-group">
          <div class="nav-group-title">交易管理</div>
          <RouterLink
            v-for="item in tradeNav"
            :key="item.path"
            :to="item.path"
            class="nav-item"
            :class="{ active: isActive(item.path) }"
          >
            <el-icon><component :is="item.icon" /></el-icon>
            <span>{{ item.label }}</span>
          </RouterLink>
        </div>
        <div v-if="!auth.isAdmin" class="nav-group">
          <div class="nav-group-title">接入管理</div>
          <RouterLink
            v-for="item in accessNav"
            :key="item.path"
            :to="item.path"
            class="nav-item"
            :class="{ active: isActive(item.path) }"
          >
            <el-icon><component :is="item.icon" /></el-icon>
            <span>{{ item.label }}</span>
          </RouterLink>
        </div>
        <div v-if="auth.isAdmin" class="nav-group">
          <div class="nav-group-title">平台管理</div>
          <RouterLink
            v-for="item in adminNav"
            :key="item.path"
            :to="item.path"
            class="nav-item"
            :class="{ active: isActive(item.path) }"
          >
            <el-icon><component :is="item.icon" /></el-icon>
            <span>{{ item.label }}</span>
          </RouterLink>
        </div>
      </nav>

      <div class="sidebar-footer">
        <span class="env-dot" />
        <span>v0.1.0 · 本地环境</span>
      </div>
    </aside>

    <div class="body">
      <header class="topbar">
        <el-breadcrumb separator="/">
          <el-breadcrumb-item :to="{ path: '/overview' }">控制台</el-breadcrumb-item>
          <el-breadcrumb-item>{{ pageTitle }}</el-breadcrumb-item>
        </el-breadcrumb>

        <div class="topbar-right">
          <span class="health-badge">
            <span class="dot" />
            服务运行中
          </span>
          <el-dropdown trigger="click" @command="onCommand">
            <div class="user-chip">
              <div class="avatar">{{ avatarText }}</div>
              <div class="user-meta">
                <span class="name">{{ auth.user?.username }}</span>
                <span class="role">{{ auth.isAdmin ? '平台管理员' : '商户用户' }}</span>
              </div>
              <el-icon class="caret"><ArrowDown /></el-icon>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled>
                  {{ auth.user?.merchantId || '全平台数据' }}
                </el-dropdown-item>
                <el-dropdown-item divided command="logout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <main class="main">
        <router-view v-slot="{ Component }">
          <transition name="fade" mode="out-in">
            <component :is="Component" />
          </transition>
        </router-view>
      </main>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import {
  ArrowDown,
  Bell,
  CircleCheck,
  CreditCard,
  DataLine,
  Document,
  Goods,
  Key,
  Memo,
  Money,
  Odometer,
  RefreshLeft,
  Shop,
  Tickets,
  User,
  Wallet,
  Warning
} from '@element-plus/icons-vue'

import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const tradeNav = [
  { path: '/overview', label: '运营总览', icon: Odometer },
  { path: '/payments', label: '支付单', icon: Wallet },
  { path: '/refunds', label: '退款单', icon: RefreshLeft },
  { path: '/webhooks', label: 'Webhook 投递', icon: Bell },
  { path: '/billing/plans', label: '套餐', icon: Goods },
  { path: '/billing/subscriptions', label: '订阅', icon: Tickets },
  { path: '/billing/invoices', label: '账单', icon: Document },
  { path: '/billing/charge-attempts', label: '扣款尝试', icon: CreditCard },
  { path: '/manual-reviews', label: '人工结案', icon: CircleCheck },
  { path: '/settlements', label: '结算', icon: Money },
  { path: '/reconciliation', label: '对账批次', icon: DataLine },
  { path: '/reconciliation/tickets', label: '差异工单', icon: Warning }
]

const accessNav = [{ path: '/api-keys', label: '我的 API Key', icon: Key }]

const adminNav = [
  { path: '/billing/ledger-integrity', label: '账本巡检', icon: DataLine },
  { path: '/reconciliation/statements', label: '渠道流水', icon: Tickets },
  { path: '/merchants', label: '商户管理', icon: Shop },
  { path: '/users', label: '账号管理', icon: User },
  { path: '/audit-logs', label: '审计日志', icon: Memo }
]

const pageTitle = computed(() => {
  const path = route.path
  if (path.startsWith('/manual-reviews')) return '人工结案台账'
  if (path.startsWith('/overview')) return '运营总览'
  if (path.startsWith('/payments/')) return '支付单详情'
  if (path.startsWith('/payments')) return '支付单'
  if (path.startsWith('/refunds/')) return '退款详情'
  if (path.startsWith('/refunds')) return '退款单'
  if (path.startsWith('/api-keys')) return '我的 API Key'
  if (path.startsWith('/webhooks')) return 'Webhook 投递'
  if (path.startsWith('/merchants')) return '商户管理'
  if (path.startsWith('/users')) return '账号管理'
  if (path.startsWith('/billing/plans')) return '套餐'
  if (path.startsWith('/billing/subscriptions')) return '订阅'
  if (path.startsWith('/billing/invoices')) return '账单'
  if (path.startsWith('/billing/charge-attempts')) return '扣款尝试'
  if (path.startsWith('/settlements')) return '结算'
  if (path.startsWith('/billing/ledger-integrity')) return '账本巡检'
  if (path.startsWith('/audit-logs')) return '审计日志'
  if (path.startsWith('/reconciliation/statements')) return '渠道流水'
  if (path.startsWith('/reconciliation/tickets')) return '差异工单'
  if (path.startsWith('/reconciliation/')) return '对账明细'
  if (path.startsWith('/reconciliation')) return '对账批次'
  return '控制台'
})

const avatarText = computed(() => (auth.user?.username ?? 'U').slice(0, 1).toUpperCase())

function isActive(path: string): boolean {
  if (
    path === '/reconciliation' &&
    (route.path.startsWith('/reconciliation/statements') ||
      route.path.startsWith('/reconciliation/tickets'))
  ) {
    return false
  }
  return route.path === path || route.path.startsWith(`${path}/`)
}

async function onCommand(command: string): Promise<void> {
  if (command !== 'logout') {
    return
  }
  await auth.logout()
  router.push({ name: 'login' })
}
</script>

<style scoped>
.shell {
  display: flex;
  height: 100vh;
  overflow: hidden;
}

.sidebar {
  display: flex;
  flex: none;
  flex-direction: column;
  width: 232px;
  background: linear-gradient(180deg, #0b1729 0%, #0d1b30 100%);
  border-right: 1px solid rgba(148, 163, 184, 0.12);
}

.brand {
  display: flex;
  gap: 12px;
  align-items: center;
  height: 64px;
  padding: 0 20px;
  border-bottom: 1px solid rgba(148, 163, 184, 0.12);
}

.brand-mark {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  font-size: 17px;
  font-weight: 700;
  color: #fff;
  background: linear-gradient(135deg, #3b82f6 0%, #1d4ed8 100%);
  border-radius: 9px;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.35);
}

.brand-text {
  display: flex;
  flex-direction: column;
  gap: 1px;
  line-height: 1.2;
}

.brand-name {
  font-size: 15px;
  font-weight: 600;
  color: #f8fafc;
  letter-spacing: 0.02em;
}

.brand-sub {
  font-size: 9px;
  color: #64748b;
  letter-spacing: 0.14em;
}

.nav {
  flex: 1;
  padding: 18px 12px;
  overflow-y: auto;
}

.nav-group + .nav-group {
  margin-top: 22px;
}

.nav-group-title {
  padding: 0 10px;
  margin-bottom: 8px;
  font-size: 10.5px;
  color: #5b6b82;
  letter-spacing: 0.12em;
}

.nav-item {
  position: relative;
  display: flex;
  gap: 10px;
  align-items: center;
  padding: 9px 12px;
  margin-bottom: 2px;
  font-size: 13px;
  color: #a7b4c7;
  border-radius: 8px;
  transition:
    background 0.15s ease,
    color 0.15s ease;
}

.nav-item:hover {
  color: #e2e8f0;
  background: rgba(148, 163, 184, 0.08);
}

.nav-item.active {
  font-weight: 500;
  color: #fff;
  background: linear-gradient(90deg, rgba(37, 99, 235, 0.28) 0%, rgba(37, 99, 235, 0.12) 100%);
}

.nav-item.active::before {
  position: absolute;
  top: 50%;
  left: -12px;
  width: 3px;
  height: 18px;
  content: '';
  background: #3b82f6;
  border-radius: 0 3px 3px 0;
  transform: translateY(-50%);
}

.nav-item .el-icon {
  font-size: 16px;
}

.sidebar-footer {
  display: flex;
  gap: 8px;
  align-items: center;
  padding: 16px 22px;
  font-size: 11px;
  color: #5b6b82;
  border-top: 1px solid rgba(148, 163, 184, 0.1);
}

.env-dot {
  width: 6px;
  height: 6px;
  background: #22c55e;
  border-radius: 50%;
  box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.15);
}

.body {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
}

.topbar {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  height: 64px;
  padding: 0 24px;
  background: #fff;
  border-bottom: 1px solid var(--panel-border);
}

.topbar-right {
  display: flex;
  gap: 18px;
  align-items: center;
}

.health-badge {
  display: inline-flex;
  gap: 7px;
  align-items: center;
  padding: 4px 10px;
  font-size: 12px;
  color: #067647;
  background: #ecfdf3;
  border-radius: 999px;
}

.health-badge .dot {
  width: 6px;
  height: 6px;
  background: #17b26a;
  border-radius: 50%;
}

.user-chip {
  display: flex;
  gap: 10px;
  align-items: center;
  padding: 4px 6px;
  border-radius: 8px;
  cursor: pointer;
  outline: none;
}

.user-chip:hover {
  background: #f8fafc;
}

.avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  font-size: 13px;
  font-weight: 600;
  color: #1d4ed8;
  background: #e0eaff;
  border-radius: 50%;
}

.user-meta {
  display: flex;
  flex-direction: column;
  gap: 1px;
  line-height: 1.2;
}

.user-meta .name {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-strong);
}

.user-meta .role {
  font-size: 11px;
  color: var(--text-muted);
}

.caret {
  font-size: 12px;
  color: var(--text-faint);
}

.main {
  flex: 1;
  padding: 24px;
  overflow-y: auto;
}

@media (max-width: 820px) {
  .sidebar {
    width: 64px;
  }

  .brand {
    justify-content: center;
    padding: 0;
  }

  .brand-text,
  .nav-group-title,
  .nav-item span,
  .sidebar-footer span {
    display: none;
  }

  .nav {
    padding: 18px 10px;
  }

  .nav-item {
    justify-content: center;
    padding: 10px 0;
  }

  .nav-item.active::before {
    left: -10px;
  }

  .main {
    padding: 16px;
  }

  .health-badge {
    display: none;
  }
}
</style>
