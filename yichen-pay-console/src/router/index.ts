import { createRouter, createWebHistory } from 'vue-router'

import ConsoleLayout from '@/layouts/ConsoleLayout.vue'
import { useAuthStore } from '@/stores/auth'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
      meta: { public: true }
    },
    {
      path: '/',
      component: ConsoleLayout,
      children: [
        { path: '', redirect: '/overview' },
        {
          path: 'overview',
          name: 'overview',
          component: () => import('@/views/OverviewView.vue')
        },
        {
          path: 'payments',
          name: 'payments',
          component: () => import('@/views/PaymentListView.vue')
        },
        {
          path: 'payments/:id',
          name: 'payment-detail',
          component: () => import('@/views/PaymentDetailView.vue')
        },
        { path: 'refunds', name: 'refunds', component: () => import('@/views/RefundListView.vue') },
        {
          path: 'refunds/:id',
          name: 'refund-detail',
          component: () => import('@/views/RefundDetailView.vue')
        },
        {
          path: 'api-keys',
          name: 'api-keys',
          component: () => import('@/views/MyApiKeysView.vue')
        },
        {
          path: 'webhooks',
          name: 'webhooks',
          component: () => import('@/views/WebhookDeliveryView.vue')
        },
        {
          path: 'billing/subscriptions',
          name: 'subscriptions',
          component: () => import('@/views/SubscriptionListView.vue')
        },
        {
          path: 'billing/invoices',
          name: 'invoices',
          component: () => import('@/views/InvoiceListView.vue')
        },
        {
          path: 'billing/subscriptions/:subscriptionId',
          name: 'subscription-detail',
          component: () => import('@/views/SubscriptionDetailView.vue')
        },
        {
          path: 'billing/invoices/:invoiceId',
          name: 'invoice-detail',
          component: () => import('@/views/InvoiceDetailView.vue')
        },
        {
          path: 'billing/plans',
          name: 'plans',
          component: () => import('@/views/PlanListView.vue')
        },
        {
          path: 'settlements',
          name: 'settlements',
          component: () => import('@/views/SettlementListView.vue')
        },
        {
          path: 'billing/charge-attempts',
          name: 'charge-attempts',
          component: () => import('@/views/ChargeAttemptView.vue')
        },
        {
          path: 'manual-reviews',
          name: 'manual-reviews',
          component: () => import('@/views/ManualReviewLogView.vue')
        },
        {
          path: 'billing/ledger-integrity',
          name: 'ledger-integrity',
          component: () => import('@/views/LedgerIntegrityView.vue'),
          meta: { admin: true }
        },
        {
          path: 'audit-logs',
          name: 'audit-logs',
          component: () => import('@/views/AuditLogView.vue'),
          meta: { admin: true }
        },
        {
          path: 'merchants',
          name: 'merchants',
          component: () => import('@/views/MerchantListView.vue'),
          meta: { admin: true }
        },
        {
          path: 'users',
          name: 'users',
          component: () => import('@/views/UserListView.vue'),
          meta: { admin: true }
        },
        {
          path: 'reconciliation',
          name: 'reconciliation',
          component: () => import('@/views/ReconciliationListView.vue')
        },
        {
          path: 'reconciliation/statements',
          name: 'reconciliation-statements',
          component: () => import('@/views/ChannelStatementView.vue'),
          meta: { admin: true }
        },
        {
          // 必须排在 reconciliation/:batchId 之前：Vue Router 按声明顺序匹配，
          // 否则 tickets 会被当成批次号（ADR 0072 第 5 条）
          path: 'reconciliation/tickets',
          name: 'reconciliation-tickets',
          component: () => import('@/views/ReconciliationTicketView.vue')
        },
        {
          // 同样要排在 reconciliation/:batchId 之前，否则第一个路径段会被当成批次号
          path: 'reconciliation/tickets/:ticketId',
          name: 'reconciliation-ticket-detail',
          component: () => import('@/views/ReconciliationTicketDetailView.vue')
        },
        {
          path: 'reconciliation/:batchId',
          name: 'reconciliation-detail',
          component: () => import('@/views/ReconciliationDetailView.vue')
        }
      ]
    },
    { path: '/:pathMatch(.*)*', redirect: '/payments' }
  ]
})

router.beforeEach(async (to) => {
  if (to.meta.public) {
    return true
  }
  const auth = useAuthStore()
  await auth.fetchMe()
  if (!auth.user) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  if (to.meta.admin === true && !auth.isAdmin) {
    return { path: '/payments' }
  }
  return true
})

export default router
