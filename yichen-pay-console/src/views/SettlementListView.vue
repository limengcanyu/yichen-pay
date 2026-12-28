<template>
  <div>
    <PageHeader
      title="结算"
      description="把商户待结算净额单据化：按业务日区间从账本取凭证生成批次，逐笔可查；确认后登记出账（写 JE-SETTLE 凭证，钱由运营线下划出）"
    >
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button :icon="Calendar" @click="openMonthly">月报</el-button>
        <el-button v-if="isAdmin" type="primary" :icon="Plus" @click="openGenerate">
          生成批次
        </el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filter-bar">
        <el-select v-model="filters.status" placeholder="全部状态" clearable style="width: 140px">
          <el-option
            v-for="item in STATUS_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-input
          v-model="filters.currency"
          placeholder="币种（如 CNY）"
          clearable
          style="width: 160px"
        />
        <el-button type="primary" @click="load">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无结算批次">
        <el-table-column label="批次号" min-width="200">
          <template #default="{ row }">
            <el-link type="primary" class="mono" @click="openDetail(row)">
              {{ row.id }}
            </el-link>
          </template>
        </el-table-column>
        <el-table-column label="商户" min-width="180">
          <template #default="{ row }">
            <div>{{ row.merchantName || '-' }}</div>
            <div class="cell-sub mono muted">{{ row.merchantId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="币种" width="80">
          <template #default="{ row }">{{ row.currency }}</template>
        </el-table-column>
        <el-table-column label="结算期间（半开区间）" min-width="200">
          <template #default="{ row }">
            <span class="mono">{{ row.periodStart }} ~ {{ row.periodEnd }}</span>
          </template>
        </el-table-column>
        <el-table-column label="收款" width="130" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.paidMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="退款" width="130" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.refundedMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="净额" width="140" align="right">
          <template #default="{ row }">
            <span class="mono" :class="{ negative: row.netMinor < 0 }">
              {{ formatAmount(row.netMinor, row.currency) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="凭证" width="80" align="right">
          <template #default="{ row }">{{ row.itemCount }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="150" align="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'DRAFT'"
              link
              type="primary"
              :loading="actingId === row.id"
              @click="confirmRow(row)"
            >
              确认
            </el-button>
            <el-button
              v-if="isAdmin && row.status === 'CONFIRMED'"
              link
              type="success"
              :loading="actingId === row.id"
              @click="settleRow(row)"
            >
              出账
            </el-button>
            <el-button
              v-if="isAdmin && row.status === 'SETTLED'"
              link
              type="warning"
              :loading="actingId === row.id"
              @click="reverseRow(row)"
            >
              冲红
            </el-button>
            <el-button
              v-if="isAdmin && (row.status === 'DRAFT' || row.status === 'CONFIRMED')"
              link
              type="danger"
              :loading="actingId === row.id"
              @click="voidRow(row)"
            >
              作废
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">共 {{ rows.length }} 条 · 最多展示 {{ filters.limit }} 条</span>
      </div>
    </div>

    <el-drawer v-model="detailVisible" title="结算批次明细" size="680px">
      <template v-if="detail">
        <div class="detail-grid">
          <div class="detail-item">
            <div class="label">批次号</div>
            <div class="value mono">{{ detail.batch.id }}</div>
          </div>
          <div class="detail-item">
            <div class="label">状态</div>
            <div class="value">
              <span class="status-pill" :class="statusClass(detail.batch.status)">
                {{ statusLabel(detail.batch.status) }}
              </span>
            </div>
          </div>
          <div class="detail-item">
            <div class="label">结算期间（含起不含止）</div>
            <div class="value mono">
              {{ detail.batch.periodStart }} ~ {{ detail.batch.periodEnd }}
            </div>
          </div>
          <div class="detail-item">
            <div class="label">净额</div>
            <div class="value strong mono" :class="{ negative: detail.batch.netMinor < 0 }">
              {{ formatAmount(detail.batch.netMinor, detail.batch.currency) }}
            </div>
          </div>
          <div v-if="detail.batch.voidReason" class="detail-item">
            <div class="label">作废原因</div>
            <div class="value">{{ detail.batch.voidReason }}</div>
          </div>
          <div v-if="detail.batch.settledAt" class="detail-item">
            <div class="label">出账时间</div>
            <div class="value time">{{ formatTime(detail.batch.settledAt) }}</div>
          </div>
          <div v-if="detail.batch.settledAt" class="detail-item">
            <div class="label">结算凭证</div>
            <div class="value mono">{{ detail.batch.journalEntryNo || '无（净额为零）' }}</div>
          </div>
          <div v-if="detail.batch.reversedAt" class="detail-item">
            <div class="label">冲红时间</div>
            <div class="value time">{{ formatTime(detail.batch.reversedAt) }}</div>
          </div>
          <div v-if="detail.batch.reversedAt" class="detail-item">
            <div class="label">反向凭证</div>
            <div class="value mono">
              {{ detail.batch.reversalEntryNo || '无（净额为零）' }}
            </div>
          </div>
          <div v-if="detail.batch.reversalReason" class="detail-item">
            <div class="label">冲红原因</div>
            <div class="value">{{ detail.batch.reversalReason }}</div>
          </div>
        </div>

        <el-alert
          v-if="detail.blockers.openDiffTickets > 0"
          type="error"
          :closable="false"
          show-icon
          :title="blockerTitle"
        />
        <el-alert
          v-if="detail.batch.status === 'REVERSED'"
          type="warning"
          :closable="false"
          show-icon
          title="已冲红：原结算凭证保留，另有一张借 1101 / 贷 2201 的反向凭证把出账抵消；同区间已释放，可重新生成"
        />
        <el-alert
          v-else-if="detail.batch.status === 'SETTLED'"
          type="success"
          :closable="false"
          show-icon
          title="已出账：借 2201 商户待结算、贷 1101 渠道应收，待结算余额已扣减；改数走冲红，不能作废"
        />
        <el-alert
          v-else
          type="info"
          :closable="false"
          show-icon
          title="未出账：本批次只把金额单据化，不产生凭证，也不改动商户待结算余额"
        />

        <el-table :data="detail.items" empty-text="没有明细">
          <el-table-column label="凭证号" min-width="220">
            <template #default="{ row }">
              <span class="mono">{{ row.entryNo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="类型" width="90">
            <template #default="{ row }">{{ itemKindLabel(row.kind) }}</template>
          </el-table-column>
          <el-table-column label="金额" width="140" align="right">
            <template #default="{ row }">
              <span class="mono">{{ formatAmount(row.amountMinor, row.currency) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="发生时间" min-width="170">
            <template #default="{ row }">
              <span class="time">{{ formatTime(row.occurredAt) }}</span>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="canIssueStatement" class="section-head">
          <span>对账单（发给商户核对的那份数）</span>
          <el-button
            type="primary"
            size="small"
            :loading="issuingStatement"
            @click="issueStatement"
          >
            生成对账单
          </el-button>
        </div>
        <el-table
          v-if="statements.length"
          :data="statements"
          empty-text="还没有对账单"
          size="small"
        >
          <el-table-column label="对账单号" min-width="160">
            <template #default="{ row }">
              <span class="mono">{{ row.id }}</span>
            </template>
          </el-table-column>
          <el-table-column label="生成时状态" width="110">
            <template #default="{ row }">{{ statementStatusLabel(row.batchStatus) }}</template>
          </el-table-column>
          <el-table-column label="净额" width="130" align="right">
            <template #default="{ row }">
              <span class="mono">{{ formatAmount(row.netMinor, row.currency) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="凭证" width="70" align="right">
            <template #default="{ row }">{{ row.itemCount }}</template>
          </el-table-column>
          <el-table-column label="生成时间" min-width="170">
            <template #default="{ row }">
              <span class="time">{{ formatTime(row.generatedAt) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="downloadStatement(row)">CSV</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="canIssueStatement && !statements.length" class="hint statement-hint">
          还没有对账单。对账单是快照：生成之后即使批次被冲红，这份文件也不会变。
        </div>
      </template>
    </el-drawer>

    <el-drawer v-model="monthlyVisible" title="结算月报" size="60%">
      <div class="monthly-bar">
        <el-date-picker
          v-model="monthly.month"
          type="month"
          value-format="YYYY-MM"
          placeholder="选择月份"
          :clearable="false"
          @change="loadMonthly"
        />
        <el-input
          v-if="isAdmin"
          v-model="monthly.merchantId"
          placeholder="商户号（留空看全平台）"
          clearable
          style="width: 220px"
          @change="loadMonthly"
        />
        <el-button :icon="Refresh" @click="loadMonthly">刷新</el-button>
        <el-button :icon="Download" @click="downloadMonthly">下载 CSV</el-button>
      </div>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="月报是查询不是凭证：批次事后被冲红时，历史月份的数字会跟着变（钱确实退回去了）。要发给商户的定稿走对账单快照。"
      />

      <div v-if="monthlyView && monthlyView.totals.length" class="monthly-cards">
        <div v-for="bucket in monthlyView.totals" :key="bucket.currency" class="monthly-card">
          <div class="monthly-card-head">
            <span class="monthly-currency">{{ bucket.currency }}</span>
            <span class="cell-sub">当月净出账</span>
          </div>
          <div class="monthly-net mono" :class="{ negative: bucket.netMinor < 0 }">
            {{ formatAmount(bucket.netMinor, bucket.currency) }}
          </div>
          <div class="monthly-row">
            <span>出账 {{ bucket.settledCount }} 笔</span>
            <span class="mono">{{ formatAmount(bucket.settledMinor, bucket.currency) }}</span>
          </div>
          <div class="monthly-row">
            <span>冲红 {{ bucket.reversedCount }} 笔</span>
            <span class="mono">{{ formatAmount(bucket.reversedMinor, bucket.currency) }}</span>
          </div>
        </div>
      </div>

      <el-table
        v-loading="monthlyLoading"
        :data="monthlyView?.events ?? []"
        empty-text="这个月没有资金流"
      >
        <el-table-column label="发生时间" min-width="170">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.occurredAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="方向" width="90">
          <template #default="{ row }">
            <span
              class="status-pill"
              :class="row.direction === 'SETTLE' ? 'is-success' : 'is-warning'"
            >
              {{ directionLabel(row.direction) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="批次号" min-width="190">
          <template #default="{ row }">
            <el-link type="primary" class="mono" @click="openDetailById(row.batchId)">
              {{ row.batchId }}
            </el-link>
          </template>
        </el-table-column>
        <el-table-column label="商户" min-width="170">
          <template #default="{ row }">
            <div>{{ row.merchantName || '-' }}</div>
            <div class="cell-sub mono muted">{{ row.merchantId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="期间" min-width="190">
          <template #default="{ row }">
            <span class="mono">{{ row.periodStart }} ~ {{ row.periodEnd }}</span>
          </template>
        </el-table-column>
        <el-table-column label="金额" width="140" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.netMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="批次状态" width="100">
          <template #default="{ row }">{{ statusLabel(row.batchStatus) }}</template>
        </el-table-column>
      </el-table>
      <div class="hint">
        跨月冲红会让同一批次出现两次：出账算在出账那个月，冲红算在冲红那个月。净额为 0
        的批次不产生凭证，不进月报。
      </div>

      <div class="section-head monthly-statement-head">
        <span>月度对账单（把上面这个月冻结成发给商户的定稿）</span>
        <div class="monthly-statement-bar">
          <el-select
            v-model="statementCurrency"
            placeholder="币种"
            style="width: 120px"
            filterable
            allow-create
          >
            <el-option
              v-for="bucket in monthlyView?.totals ?? []"
              :key="bucket.currency"
              :label="bucket.currency"
              :value="bucket.currency"
            />
          </el-select>
          <el-button
            type="primary"
            size="small"
            :loading="generatingStatement"
            @click="generateStatement"
          >
            生成对账单
          </el-button>
          <el-button v-if="isAdmin" size="small" :loading="batchGenerating" @click="openBatch">
            批量出单
          </el-button>
          <el-button size="small" :loading="bundleDownloading" @click="downloadStatementBundle">
            打包下载
          </el-button>
          <el-button v-if="isAdmin" size="small" :loading="coverageLoading" @click="openCoverage">
            出单覆盖
          </el-button>
          <el-button v-if="isAdmin" size="small" :loading="scanLoading" @click="openScan">
            漂移体检
          </el-button>
        </div>
      </div>
      <el-table :data="monthStatements" empty-text="这个月还没出过对账单" size="small">
        <el-table-column label="对账单号" min-width="170">
          <template #default="{ row }">
            <span class="mono">{{ row.id }}</span>
          </template>
        </el-table-column>
        <el-table-column label="版本" width="100">
          <template #default="{ row }">
            <span v-if="row.versionCount > 1" :class="versionClass(row)">
              {{ versionLabel(row) }}
            </span>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="月份" width="100">
          <template #default="{ row }">{{ row.month }}</template>
        </el-table-column>
        <el-table-column label="币种" width="80">
          <template #default="{ row }">{{ row.currency }}</template>
        </el-table-column>
        <el-table-column label="净额" width="150" align="right">
          <template #default="{ row }">
            <span class="mono" :class="{ negative: row.netMinor < 0 }">
              {{ formatAmount(row.netMinor, row.currency) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="事件" width="90" align="right">
          <template #default="{ row }">
            <span class="cell-sub">出账 {{ row.settledCount }} / 冲红 {{ row.reversedCount }}</span>
          </template>
        </el-table-column>
        <el-table-column label="商户" min-width="160">
          <template #default="{ row }">
            <div>{{ row.merchantName || '-' }}</div>
            <div class="cell-sub mono muted">{{ row.merchantId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="生成时间" min-width="170">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.generatedAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="160" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="downloadMonthStatement(row.id)"
              >下载 CSV</el-button
            >
            <el-button
              link
              type="primary"
              :loading="driftLoading && driftStatementId === row.id"
              @click="openDrift(row)"
              >自检</el-button
            >
          </template>
        </el-table-column>
      </el-table>
      <div class="hint">
        对账单只增不改：内容没变时重复点「生成」拿回的是同一份；该批次事后冲红、数字变了才会补发新的一份，
        历史那份保持原样——商户拿到的数不会在月底被改掉。该月该币种没有结算资金时后端直接拒绝。
        「打包下载」一次取走这个月该币种的全部对账单：一个 zip 里一份索引 + 每单一 CSV，
        同一商户只放最新那一份，月末发给几十家商户不用一个个点。
        「自检」比这一份与当期月报：快照出单之后批次又冲红过，两边就会不一样——单据本身不用改。
      </div>
    </el-drawer>

    <el-dialog v-model="coverageVisible" title="出单覆盖" width="860px">
      <div class="batch-summary coverage-summary">
        <span>应当出 {{ coverage?.expected ?? 0 }}</span>
        <span class="batch-created">已覆盖 {{ coverage?.covered ?? 0 }}</span>
        <span class="batch-failed">缺失 {{ coverage?.missing ?? 0 }}</span>
        <span class="batch-skipped">多版本 {{ coverage?.multiVersion ?? 0 }}</span>
        <span class="batch-reused">额外 {{ coverage?.extra ?? 0 }}</span>
      </div>
      <el-alert
        v-if="coverage?.truncated"
        type="warning"
        :closable="false"
        show-icon
        title="还有没列出来的商户：按商户收窄或换币种再看"
      />
      <el-table :data="coverage?.rows ?? []" size="small" empty-text="这个月该币种没有任何单据">
        <el-table-column label="商户号" min-width="160">
          <template #default="{ row }">
            <span class="mono">{{ row.merchantId }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <span :class="coverageStatusClass(row.status)">{{
              coverageStatusLabel(row.status)
            }}</span>
          </template>
        </el-table-column>
        <el-table-column label="份数" width="70">
          <template #default="{ row }">{{ row.statementCount }}</template>
        </el-table-column>
        <el-table-column label="最新单据" min-width="150">
          <template #default="{ row }">
            <span class="mono">{{ row.latestStatementId || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="净额" width="140">
          <template #default="{ row }">
            <span class="mono">{{
              row.latestNetMinor === null
                ? '-'
                : formatAmount(row.latestNetMinor, coverage?.currency ?? '')
            }}</span>
          </template>
        </el-table-column>
        <el-table-column label="生成时间" width="170">
          <template #default="{ row }">{{
            row.latestGeneratedAt ? formatTime(row.latestGeneratedAt) : '-'
          }}</template>
        </el-table-column>
        <el-table-column label="操作" width="150">
          <template #default="{ row }">
            <el-button
              v-if="row.statementCount === 0 && row.expected"
              size="small"
              type="primary"
              :loading="repairingMerchantId === row.merchantId"
              :disabled="!!repairingMerchantId && repairingMerchantId !== row.merchantId"
              @click="repairCoverageRow(row)"
            >
              补出单
            </el-button>
            <el-button
              v-else-if="row.statementCount > 0"
              size="small"
              :type="versionMerchantId === row.merchantId ? 'primary' : 'default'"
              :loading="versionsLoading && versionMerchantId === row.merchantId"
              @click="toggleCoverageVersions(row)"
            >
              {{ versionMerchantId === row.merchantId ? '收起' : '看版本' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="versionMerchantId" class="coverage-versions">
        <div class="section-head">
          <span class="mono">{{ versionMerchantId }}</span> 在本月的单据（共
          {{ versions.length }} 份，最新在最前）
        </div>
        <el-table :data="versions" size="small" empty-text="这一户这个月该币种没有单据">
          <el-table-column label="对账单号" min-width="170">
            <template #default="{ row }">
              <span class="mono">{{ row.id }}</span>
            </template>
          </el-table-column>
          <el-table-column label="净额" width="140">
            <template #default="{ row }">
              <span class="mono" :class="{ negative: row.netMinor < 0 }">{{
                formatAmount(row.netMinor, row.currency)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="事件数" width="90">
            <template #default="{ row }">{{ row.eventCount }}</template>
          </el-table-column>
          <el-table-column label="生成时间" width="170">
            <template #default="{ row }">{{ formatTime(row.generatedAt) }}</template>
          </el-table-column>
          <el-table-column label="生成人" min-width="120">
            <template #default="{ row }">{{ row.generatedBy || '-' }}</template>
          </el-table-column>
        </el-table>
        <div class="hint">
          同月同币种多份是冲红后补发的历史：旧的那份按 ADR 0100 保持原样，发给商户只发最上面这份。
        </div>
      </div>
      <div class="hint">
        覆盖是「此刻」的视图：缺失＝该出没出，多版本＝冲红补发过，额外＝没有资金流却有单。
        异常排在最前面，打开第一屏就是待办；它只读不落库，出单、冲红、补发都会让它跟着变。
        缺失行可直接补出单（单户提交，结论会报四个计数，跳过即口径不一致），有单的行可看版本。
      </div>
    </el-dialog>

    <el-dialog v-model="scanVisible" title="漂移体检" width="860px" @closed="resetScan">
      <div v-loading="scanLoading" class="scan-body">
        <template v-if="scan">
          <div class="scan-counts">
            <div class="scan-count">
              <span class="scan-count-value mono">{{ scan.scanned }}</span>
              <span class="scan-count-label">扫描单据</span>
            </div>
            <div class="scan-count">
              <span class="scan-count-value mono">{{ scan.matched }}</span>
              <span class="scan-count-label">一致</span>
            </div>
            <div class="scan-count scan-count-drift">
              <span class="scan-count-value mono">{{ scan.drifted }}</span>
              <span class="scan-count-label">漂移</span>
            </div>
            <div class="scan-count scan-count-gone">
              <span class="scan-count-value mono">{{ scan.gone }}</span>
              <span class="scan-count-label">已消失</span>
            </div>
          </div>
          <div class="hint scan-scope">
            {{ scan.month }} · {{ scan.currency }}：只体检「已经出了的单」；该出没出看出单覆盖。
          </div>
          <el-alert
            v-if="scan.truncated"
            type="warning"
            :closable="false"
            show-icon
            title="只扫了前 200 份，还有没扫到的"
          >
            <div class="hint">
              这个月单据特别多，可以按月报的商户号收窄后再扫；没列出来不等于没问题。
            </div>
          </el-alert>
          <el-alert
            v-if="!scan.rows.length"
            type="success"
            :closable="false"
            show-icon
            title="这个月已出的单全部与当期月报一致"
          />
          <el-table v-else :data="scan.rows" size="small" max-height="360">
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <span :class="scanStatusClass(row.status)">{{ scanStatusLabel(row.status) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="对账单号" min-width="170">
              <template #default="{ row }">
                <span class="mono">{{ row.statementId }}</span>
              </template>
            </el-table-column>
            <el-table-column label="商户号" min-width="150">
              <template #default="{ row }">
                <span class="cell-sub mono">{{ row.merchantId }}</span>
              </template>
            </el-table-column>
            <el-table-column label="差异" min-width="220">
              <template #default="{ row }">{{ scanSummary(row) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="130" align="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.status === 'DRIFT'"
                  link
                  type="primary"
                  size="small"
                  :loading="repairingStatementId === row.statementId"
                  @click="repairScanRow(row)"
                >
                  补发
                </el-button>
                <el-button link type="primary" size="small" @click="openDriftFromScan(row)">
                  自检
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </template>
      </div>
      <div class="hint">
        体检是「此刻」的整月视图：冲红、补退款、补发都会让它跟着变，重新点一次就重算。
        要看某一单到底差哪几项，点那一行的「自检」；数字变了的可以就地「补发」——
        按当期口径追加一份新的，旧单保持原样，发给商户只发新的那份。
      </div>
      <template #footer>
        <el-button @click="scanVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="driftVisible" title="口径自检" width="620px" @closed="resetDrift">
      <div v-loading="driftLoading" class="drift-body">
        <template v-if="drift">
          <div class="drift-head">
            <span class="mono">{{ drift.statementId }}</span>
            <span class="cell-sub mono">{{ drift.merchantId }}</span>
            <span class="cell-sub">{{ drift.month }} · {{ drift.currency }}</span>
          </div>
          <el-alert
            v-if="drift.status === 'MATCH'"
            type="success"
            :closable="false"
            show-icon
            title="这份单与当期月报一致（六项全等）"
          />
          <template v-else-if="drift.status === 'GONE'">
            <el-alert
              type="error"
              :closable="false"
              show-icon
              title="当期这个商户这个月这个币种已经没有任何事件"
            />
            <div class="hint">
              单据是出单那一刻的快照，不跟着后面发生的事改；这一份仍然有效，只是当月已无资金流可对。
            </div>
          </template>
          <template v-else>
            <el-alert
              type="warning"
              :closable="false"
              show-icon
              :title="`快照之后有 ${drift.fields.length} 项与当期月报不同`"
            />
            <el-table :data="drift.fields" size="small" class="drift-table">
              <el-table-column label="项目" min-width="120">
                <template #default="{ row }">{{ driftFieldLabel(row.field) }}</template>
              </el-table-column>
              <el-table-column label="单据" width="150" align="right">
                <template #default="{ row }">
                  <span class="mono">{{ driftFieldValue(row.field, row.stored) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="当期" width="150" align="right">
                <template #default="{ row }">
                  <span class="mono">{{ driftFieldValue(row.field, row.current) }}</span>
                </template>
              </el-table-column>
            </el-table>
            <div class="hint">
              差异不是错误：单据只增不改，冲红、补退款、补录都会让当期数字变。要不要补发新的一份，
              取决于商户是否已经收到旧单——这一步交给月报里的重新生成。
            </div>
          </template>
        </template>
      </div>
      <template #footer>
        <el-button @click="driftVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="batchVisible" title="批量生成月度对账单" width="760px">
      <el-form label-width="96px">
        <el-form-item label="月份">
          <el-input :model-value="batchForm.month" disabled />
        </el-form-item>
        <el-form-item label="币种">
          <el-input v-model="batchForm.currency" placeholder="CNY" />
        </el-form-item>
        <el-form-item label="商户号">
          <el-input
            v-model="batchForm.merchantIds"
            type="textarea"
            :rows="3"
            placeholder="留空 = 这个月该币种有资金流的全部商户；也可以填商户号，逗号或换行分隔"
          />
        </el-form-item>
      </el-form>
      <div class="hint">
        批量只编排不重算：每一户走的都是「生成对账单」那套口径，内容没变的返回既有那份，不会重复出单。
        该月没有资金流的商户记「跳过」而不是失败。
      </div>
      <div v-if="batchResult" class="batch-summary">
        <span>受理 {{ batchResult.requested }} 户</span>
        <span class="batch-created">新建 {{ batchResult.created }}</span>
        <span class="batch-reused">复用 {{ batchResult.reused }}</span>
        <span class="batch-skipped">跳过 {{ batchResult.skipped }}</span>
        <span class="batch-failed">失败 {{ batchResult.failed }}</span>
      </div>
      <el-table
        v-if="batchResult"
        :data="batchResult.items"
        size="small"
        max-height="320"
        empty-text="没有需要出单的商户"
      >
        <el-table-column label="商户号" min-width="170">
          <template #default="{ row }">
            <span class="mono">{{ row.merchantId }}</span>
          </template>
        </el-table-column>
        <el-table-column label="结论" width="90">
          <template #default="{ row }">
            <span :class="batchStatusClass(row.status)">{{ batchStatusLabel(row.status) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="对账单号" min-width="170">
          <template #default="{ row }">
            <span class="mono">{{ row.statementId || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="净额" width="140" align="right">
          <template #default="{ row }">
            <span v-if="row.netMinor === null" class="muted">-</span>
            <span v-else class="mono" :class="{ negative: row.netMinor < 0 }">
              {{ formatAmount(row.netMinor, batchResult?.currency) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="说明" min-width="200">
          <template #default="{ row }">
            <span class="cell-sub">{{ row.message || '-' }}</span>
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="batchVisible = false">关闭</el-button>
        <el-button type="primary" :loading="batchGenerating" @click="submitBatch">
          开始出单
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="generateVisible" title="生成结算批次" width="520px">
      <el-form label-width="96px">
        <el-form-item label="商户">
          <el-input v-model="form.merchantId" placeholder="商户号，如 MRC-DEFAULT" />
        </el-form-item>
        <el-form-item label="币种">
          <el-input v-model="form.currency" placeholder="CNY" />
        </el-form-item>
        <el-form-item label="起始日">
          <el-date-picker
            v-model="form.periodStart"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="含当天"
          />
        </el-form-item>
        <el-form-item label="结束日">
          <el-date-picker
            v-model="form.periodEnd"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="不含当天"
          />
        </el-form-item>
      </el-form>
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="区间是半开区间 [起始日, 结束日)；区间内已被其他生效批次占用的凭证会让生成失败，先作废占用的批次"
      />
      <template #footer>
        <el-button @click="generateVisible = false">取消</el-button>
        <el-button type="primary" :loading="generating" @click="submitGenerate">生成</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
// 结算批次（ADR 0092 / 0093）：列表、生成、确认、出账、作废与逐凭证明细。
// 生成、出账与作废是运营动作（平台管理员）；确认不扣钱，商户可自助确认本商户批次。
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Calendar, Download, Plus, Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import {
  confirmSettlement,
  downloadSettlementStatementCsv,
  generateSettlement,
  generateSettlementStatement,
  getSettlement,
  listSettlements,
  getSettlementMonthly,
  listSettlementStatements,
  downloadSettlementMonthlyCsv,
  generateMonthStatement,
  generateMonthStatementBatch,
  listMonthStatements,
  downloadMonthStatementBundle,
  getMonthStatementCoverage,
  getMonthStatementDrift,
  getMonthStatementDriftScan,
  downloadMonthStatementCsv,
  reverseSettlement,
  settleSettlement,
  voidSettlement
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type {
  Settlement,
  SettlementDetailView,
  SettlementMonthlyView,
  SettlementMonthStatementView,
  SettlementMonthStatementBatchView,
  SettlementMonthStatementCoverage,
  SettlementMonthStatementDriftView,
  SettlementMonthStatementDriftScan,
  SettlementStatement,
  GenerateSettlementInput
} from '@/api/types'
import { formatAmount, formatTime, statusClass } from '@/utils/format'
import { useAuthStore } from '@/stores/auth'

const STATUS_OPTIONS = [
  { value: 'DRAFT', label: '草稿' },
  { value: 'CONFIRMED', label: '已确认' },
  { value: 'SETTLED', label: '已出账' },
  { value: 'REVERSED', label: '已冲红' },
  { value: 'VOID', label: '已作废' }
]

/** 结算语境的状态文案：DRAFT 是「草稿」，不是全局的「待处理」。 */
const STATUS_LABELS: Record<string, string> = {
  DRAFT: '草稿',
  CONFIRMED: '已确认',
  SETTLED: '已出账',
  REVERSED: '已冲红',
  VOID: '已作废'
}

function statusLabel(status?: string | null): string {
  if (!status) {
    return '-'
  }
  return STATUS_LABELS[status] ?? status
}

function itemKindLabel(kind: string): string {
  return kind === 'PAYMENT' ? '收款' : '退款'
}

const auth = useAuthStore()
/** 生成与作废只给平台管理员，按钮隐藏只是省事，权限由后端拒绝。 */
const isAdmin = computed(() => auth.isAdmin)

const filters = reactive({ status: '', currency: '', limit: 50 })
const rows = ref<Settlement[]>([])
const loading = ref(false)
const actingId = ref('')

const detailVisible = ref(false)
const detail = ref<SettlementDetailView | null>(null)

const generateVisible = ref(false)
const generating = ref(false)
const form = reactive<GenerateSettlementInput>({
  merchantId: 'MRC-DEFAULT',
  currency: 'CNY',
  periodStart: '',
  periodEnd: ''
})

async function load(): Promise<void> {
  loading.value = true
  try {
    rows.value = await listSettlements({
      status: filters.status || undefined,
      currency: filters.currency ? filters.currency.trim().toUpperCase() : undefined,
      limit: filters.limit
    })
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    loading.value = false
  }
}

function reset(): void {
  filters.status = ''
  filters.currency = ''
  load()
}

async function openDetail(row: Settlement): Promise<void> {
  try {
    detail.value = await getSettlement(row.id)
    detailVisible.value = true
    await loadStatements(row.id)
  } catch (error) {
    ElMessage.error(errorMessage(error))
  }
}

/**
 * 出账闸门提示（ADR 0097）：期间内有未闭合对账差异时先说清楚，别让运营按了「出账」才看到 409。
 * 配置成只告警时降低措辞强度——钱还是会走，只是提醒这笔数没核干净。
 */
const blockerTitle = computed(() => {
  const blockers = detail.value?.blockers
  if (!blockers || blockers.openDiffTickets === 0) {
    return ''
  }
  const types = blockers.diffTypes.length > 0 ? `（${blockers.diffTypes.join('、')}）` : ''
  return blockers.enforced
    ? `该期间还有 ${blockers.openDiffTickets} 条对账差异未闭合${types}：出账会被拒绝，先处理差异工单`
    : `该期间还有 ${blockers.openDiffTickets} 条对账差异未闭合${types}：当前配置为只告警，仍可出账`
})

/** 只有认过的批次能出对账单：草稿的金额还会变，作废的不对外（ADR 0096）。 */
const canIssueStatement = computed(() => {
  const status = detail.value?.batch.status
  return status === 'CONFIRMED' || status === 'SETTLED' || status === 'REVERSED'
})

/**
 * 月报（ADR 0099）：查询不是快照。默认看当月，管理员可再按商户收窄；
 * 商户用户不需要填，后端按登录商户自切片。
 */
const monthlyVisible = ref(false)
const monthlyLoading = ref(false)
const monthlyView = ref<SettlementMonthlyView | null>(null)
const monthly = reactive({ month: currentMonth(), merchantId: '' })

function currentMonth(): string {
  const now = new Date()
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
}

function directionLabel(direction: string): string {
  return direction === 'SETTLE' ? '出账' : '冲红'
}

async function openMonthly(): Promise<void> {
  monthlyVisible.value = true
  await loadMonthly()
}

async function loadMonthly(): Promise<void> {
  monthlyLoading.value = true
  try {
    monthlyView.value = await getSettlementMonthly(
      monthly.month,
      isAdmin.value && monthly.merchantId ? monthly.merchantId.trim() : undefined
    )
    // 月报和它对账单历史总是一起看：换月份/商户时两边同时刷新，避免看到别的月的单据。
    statementCurrency.value = monthlyView.value.totals[0]?.currency ?? 'CNY'
    await loadMonthStatements()
  } catch (error) {
    monthlyView.value = null
    ElMessage.error(errorMessage(error))
  } finally {
    monthlyLoading.value = false
  }
}

async function downloadMonthly(): Promise<void> {
  try {
    await downloadSettlementMonthlyCsv(
      monthly.month,
      isAdmin.value && monthly.merchantId ? monthly.merchantId.trim() : undefined
    )
  } catch (error) {
    ElMessage.error(errorMessage(error))
  }
}

/**
 * 月度对账单（ADR 0100）：月报是查询，对账单是快照。生成后只增不改，
 * 所以徽标的月份和币种必须由运营显式选定，不跟着月报筛选器漂。
 */
const statementCurrency = ref('CNY')
const bundleDownloading = ref(false)
const monthStatements = ref<SettlementMonthStatementView[]>([])
const generatingStatement = ref(false)

async function loadMonthStatements(): Promise<void> {
  try {
    monthStatements.value = await listMonthStatements({
      month: monthly.month,
      merchantId: isAdmin.value && monthly.merchantId ? monthly.merchantId.trim() : undefined,
      limit: 20
    })
  } catch (error) {
    monthStatements.value = []
    ElMessage.error(errorMessage(error))
  }
}

async function generateStatement(): Promise<void> {
  if (!monthly.month) {
    ElMessage.warning('先选月份')
    return
  }
  if (!statementCurrency.value) {
    ElMessage.warning('先选币种')
    return
  }
  generatingStatement.value = true
  try {
    const detail = await generateMonthStatement({
      merchantId: isAdmin.value && monthly.merchantId ? monthly.merchantId.trim() : undefined,
      currency: statementCurrency.value,
      month: monthly.month
    })
    ElMessage.success(`对账单 ${detail.statement.id} 已就绪（${detail.items.length} 条事件）`)
    await loadMonthStatements()
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    generatingStatement.value = false
  }
}

/**
 * 批量出单（ADR 0101）：月末一次把这个月该发的都发出去。只给平台管理员——批量一定是跨商户的。
 * 结果逐户列出，跳过/失败都带原因，运营不需要再猜哪一家没出。
 */
const batchVisible = ref(false)
const batchGenerating = ref(false)
const batchForm = reactive({ month: '', currency: 'CNY', merchantIds: '' })
const batchResult = ref<SettlementMonthStatementBatchView | null>(null)
const coverageVisible = ref(false)
const coverageLoading = ref(false)
const coverage = ref<SettlementMonthStatementCoverage | null>(null)
/** 补出单进行中的商户号：同一时刻只放一个请求飞，其余行按钮禁用（ADR 0104）。 */
const repairingMerchantId = ref('')
/** 正在看版本的商户号；空表示没有展开任何一户。 */
const versionMerchantId = ref('')
const versions = ref<SettlementMonthStatementView[]>([])
const versionsLoading = ref(false)

const BATCH_STATUS_LABELS: Record<string, string> = {
  CREATED: '新建',
  REUSED: '复用',
  SKIPPED: '跳过',
  FAILED: '失败'
}

function batchStatusLabel(status: string): string {
  return BATCH_STATUS_LABELS[status] ?? status
}

/** 只有「失败」要红：跳过是「这月没资金」，属于正常结论。 */
function batchStatusClass(status: string): string {
  if (status === 'FAILED') {
    return 'batch-failed'
  }
  return status === 'SKIPPED' ? 'muted' : 'cell-sub'
}

function openBatch(): void {
  batchForm.month = monthly.month
  batchForm.currency = statementCurrency.value || 'CNY'
  batchForm.merchantIds = ''
  batchResult.value = null
  batchVisible.value = true
}

function parseMerchantIds(text: string): string[] | undefined {
  const ids = text
    .split(/[,，\s]+/)
    .map((item) => item.trim())
    .filter(Boolean)
  return ids.length ? ids : undefined
}

async function submitBatch(): Promise<void> {
  // 批量出单是跨商户的运营动作，只有平台管理员能触发（ADR 0101 决策 4、ADR 0158）
  if (!auth.isAdmin) {
    return
  }
  if (!batchForm.month) {
    ElMessage.warning('先选月份')
    return
  }
  if (!batchForm.currency) {
    ElMessage.warning('先选币种')
    return
  }
  batchGenerating.value = true
  try {
    batchResult.value = await generateMonthStatementBatch({
      month: batchForm.month,
      currency: batchForm.currency.trim(),
      merchantIds: parseMerchantIds(batchForm.merchantIds)
    })
    const result = batchResult.value
    ElMessage.success(
      `批量出单完成：新建 ${result.created}，复用 ${result.reused}，跳过 ${result.skipped}，失败 ${result.failed}`
    )
    await loadMonthStatements()
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    batchGenerating.value = false
  }
}

const COVERAGE_STATUS_LABELS: Record<string, string> = {
  MISSING: '缺失',
  MULTI_VERSION: '多版本',
  EXTRA: '额外',
  COVERED: '已覆盖'
}

function coverageStatusLabel(status: string): string {
  return COVERAGE_STATUS_LABELS[status] ?? status
}

/** 缺失与多版本要显眼：它们是月末真正要处理的两件事。 */
function coverageStatusClass(status: string): string {
  if (status === 'MISSING') return 'negative'
  if (status === 'MULTI_VERSION') return 'batch-skipped'
  return ''
}

/**
 * 出单覆盖（ADR 0103）：这个月该出的单与已出的单并列，异常优先。
 * 它只读，跟着月报的月份与币种走，不另设筛选器。
 */
async function openCoverage(): Promise<void> {
  // 出单覆盖是跨商户的运营视图（ADR 0103 决策 2）：后端门禁只给平台管理员，
  // 按钮已按 isAdmin 隐藏，这里再挡一层（ADR 0196）
  if (!isAdmin.value) {
    return
  }
  if (!monthly.month) {
    ElMessage.warning('先选月份')
    return
  }
  if (!statementCurrency.value) {
    ElMessage.warning('先选币种')
    return
  }
  versionMerchantId.value = ''
  versions.value = []
  coverageLoading.value = true
  try {
    await refreshCoverage()
    coverageVisible.value = true
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    coverageLoading.value = false
  }
}

/** 覆盖是「此刻」的视图，任何动作之后都要重拉，不能拿旧行改状态糊过去。 */
async function refreshCoverage(): Promise<void> {
  // 接口只给平台管理员：动作回调里也会走到这里，非管理员直接跳过（ADR 0196）
  if (!isAdmin.value) {
    return
  }
  coverage.value = await getMonthStatementCoverage({
    month: monthly.month,
    currency: statementCurrency.value,
    merchantId: monthly.merchantId ? monthly.merchantId.trim() : undefined
  })
  // 展开的那一户可能已经不在表里，收起，避免看到别的月的版本
  if (versionMerchantId.value) {
    const stillThere = (coverage.value?.rows ?? []).some(
      (row) => row.merchantId === versionMerchantId.value
    )
    if (!stillThere) {
      versionMerchantId.value = ''
      versions.value = []
    }
  }
}

/**
 * 补出单（ADR 0104）：走批量端点、只带这一户，与一次真正的批量出单同一段代码、同一份四态结论。
 * `skipped` 不是成功：它说明批量口径下这户此刻没有可出账净额，与覆盖表的 MISSING 打架，是口径漂移信号。
 */
async function repairCoverageRow(
  row: SettlementMonthStatementCoverage['rows'][number]
): Promise<void> {
  // 出单覆盖里的补发同样是批量出单，只有平台管理员能触发（ADR 0103 决策 2、ADR 0158）
  if (!auth.isAdmin) {
    return
  }
  if (!coverage.value) {
    return
  }
  repairingMerchantId.value = row.merchantId
  try {
    const result = await generateMonthStatementBatch({
      month: coverage.value.month,
      currency: coverage.value.currency,
      merchantIds: [row.merchantId]
    })
    if (result.failed > 0) {
      ElMessage.error(`补出单失败 ${result.failed} 户：${row.merchantId} —— 先看单据列表里的原因`)
    } else if (result.skipped > 0) {
      ElMessage.warning(
        `${row.merchantId} 在批量口径下没有可出账的净额（跳过 ${result.skipped}）：「缺失」与批量口径不一致，先看月报`
      )
    } else if (result.created > 0) {
      ElMessage.success(`${row.merchantId} 已出单（新建 ${result.created}）`)
    } else {
      ElMessage.success(`${row.merchantId} 已有该月单据（复用 ${result.reused}）`)
    }
    await Promise.all([loadMonthStatements(), refreshCoverage()])
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    repairingMerchantId.value = ''
  }
}

/**
 * 看版本（ADR 0104）：在覆盖对话框内就地展开这户该月该币种的全部单据，再点同一户收起。
 * 不跳去月报抽屉的单据列表——那里的筛选器绑着月报视图，改它会连带把月报也改了。
 */
async function toggleCoverageVersions(
  row: SettlementMonthStatementCoverage['rows'][number]
): Promise<void> {
  if (versionMerchantId.value === row.merchantId) {
    versionMerchantId.value = ''
    versions.value = []
    return
  }
  if (!coverage.value) {
    return
  }
  versionMerchantId.value = row.merchantId
  versions.value = []
  versionsLoading.value = true
  try {
    versions.value = await listMonthStatements({
      merchantId: row.merchantId,
      month: coverage.value.month,
      currency: coverage.value.currency,
      limit: coverage.value.rows.length + 20
    })
  } catch (error) {
    versionMerchantId.value = ''
    ElMessage.error(errorMessage(error))
  } finally {
    versionsLoading.value = false
  }
}

/**
 * 打包下载（ADR 0102）：管理员按商户筛选时只打那一家，商户用户由后端按登录态切片。
 * 空包与混币包都会被后端拒掉，所以这里只做「月份/币种已选」的前置提示。
 */
async function downloadStatementBundle(): Promise<void> {
  if (!monthly.month) {
    ElMessage.warning('先选月份')
    return
  }
  if (!statementCurrency.value) {
    ElMessage.warning('先选币种')
    return
  }
  bundleDownloading.value = true
  try {
    await downloadMonthStatementBundle(
      monthly.month,
      statementCurrency.value,
      isAdmin.value && monthly.merchantId ? monthly.merchantId.trim() : undefined
    )
    ElMessage.success('已开始下载：一个 zip，含索引与每单一 CSV')
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    bundleDownloading.value = false
  }
}

/* ---- 漂移体检（ADR 0107 / 0108）：一次扫整月，只列异常，行内「自检」进单份 ---- */
const scanVisible = ref(false)
const scanLoading = ref(false)
const scan = ref<SettlementMonthStatementDriftScan | null>(null)

/** 补发中的单号：按钮只在这一行转圈，也阻止并发点第二行。 */
const repairingStatementId = ref('')

const SCAN_STATUS_LABELS: Record<string, string> = {
  DRIFT: '漂移',
  GONE: '已消失'
}

function scanStatusLabel(status: string): string {
  return SCAN_STATUS_LABELS[status] ?? status
}

/** 已消失比数字变了更急，用红；漂移用橙。与后端排序同一套优先级。 */
function scanStatusClass(status: string): string {
  return status === 'GONE' ? 'negative' : 'batch-skipped'
}

/** 摘要只给前三个字段名 + 总数：够判断变化类型，逐项对比交给「自检」。 */
function scanSummary(row: SettlementMonthStatementDriftView): string {
  if (row.status === 'GONE') {
    return '当期已无事件'
  }
  const names = row.fields.map((field) => driftFieldLabel(field.field))
  if (!names.length) {
    return '-'
  }
  const head = names.slice(0, 3).join('、')
  return names.length > 3 ? `${head} 等 ${names.length} 项` : head
}

/**
 * 整月体检（ADR 0108）：沿用月报已选的月份与币种，不另设筛选器。
 * 只给平台管理员——后端也只放管理员，这里是体验不是权限。
 */
async function openScan(): Promise<void> {
  if (!isAdmin.value) {
    return
  }
  if (!monthly.month) {
    ElMessage.warning('先选月份')
    return
  }
  if (!statementCurrency.value) {
    ElMessage.warning('先选币种')
    return
  }
  if (scanLoading.value) {
    return
  }
  scan.value = null
  scanVisible.value = true
  scanLoading.value = true
  try {
    await refreshScan()
  } catch (error) {
    scanVisible.value = false
    ElMessage.error(errorMessage(error))
  } finally {
    scanLoading.value = false
  }
}

/** 体检是「此刻」的视图，补发之后必须重拉，不能拿旧行改状态糊过去。 */
async function refreshScan(): Promise<void> {
  // 接口只给平台管理员：动作回调里也会走到这里，非管理员直接跳过（ADR 0196）
  if (!isAdmin.value) {
    return
  }
  scan.value = await getMonthStatementDriftScan({
    month: monthly.month,
    currency: statementCurrency.value,
    merchantId: monthly.merchantId ? monthly.merchantId.trim() : undefined
  })
}

/** 关闭即清：下一次打开不闪上一次的计数。 */
/** 同组多版本时给一行一个说法（ADR 0111）：最新那份是「当前口径」，其余仍是有效凭证、只是已被取代。 */
function versionLabel(row: SettlementMonthStatementView): string {
  return row.versionNo === row.versionCount ? `v${row.versionNo} 最新` : `v${row.versionNo} 旧版`
}

function versionClass(row: SettlementMonthStatementView): string {
  return row.versionNo === row.versionCount ? 'version-latest' : 'version-old'
}

function resetScan(): void {
  scan.value = null
  repairingStatementId.value = ''
}

/** 体检行进单份自检：先关体检再开自检，不叠两层遮罩。 */
function openDriftFromScan(row: SettlementMonthStatementDriftView): void {
  scanVisible.value = false
  openDriftById(row.statementId)
}

/**
 * 补发（ADR 0110）：复用单户出单端点——内容变了追加一份新快照、没变返回既有那份，
 * 旧单按 ADR 0100 只增不改。用「返回的单号是否与当前行相同」区分两种结果，不谎报成功。
 */
async function repairScanRow(row: SettlementMonthStatementDriftView): Promise<void> {
  if (!scan.value || repairingStatementId.value) {
    return
  }
  try {
    await ElMessageBox.confirm(
      `按当期口径为 ${row.merchantId} 追加一份 ${row.month} · ${row.currency} 的新单据。` +
        '旧单保持原样（不改不删），之前发给商户的那份请自行决定是否撤回。',
      '补发月度对账单',
      { type: 'warning', confirmButtonText: '补发', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  repairingStatementId.value = row.statementId
  try {
    const detail = await generateMonthStatement({
      merchantId: row.merchantId,
      currency: row.currency,
      month: row.month
    })
    const created = detail.statement.id
    if (created === row.statementId) {
      ElMessage.warning('内容与既有单据一致，返回的是同一份——先重新体检再看')
    } else {
      ElMessage.success(`已补发 ${created}：旧单 ${row.statementId} 保持原样`)
    }
    // 体检结论只在那次扫描成立，动作后重拉，不在本地改行
    try {
      await Promise.all([refreshScan(), loadMonthStatements()])
    } catch (error) {
      ElMessage.warning(`已补发，但刷新失败：${errorMessage(error)}，请手动重跑体检`)
    }
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    repairingStatementId.value = ''
  }
}

/* ---- 口径自检（ADR 0106）：一次一份，打开即查、关闭即清 ---- */
const driftVisible = ref(false)
const driftLoading = ref(false)
const drift = ref<SettlementMonthStatementDriftView | null>(null)
/** 正在自检的单号：按钮只在这一行转圈，也防止连点同一行并发发请求。 */
const driftStatementId = ref('')

/** 字段名到中文列名；后端加了新项就回退原样显示，前端不崩。 */
const DRIFT_FIELD_LABELS: Record<string, string> = {
  settledCount: '出账笔数',
  settledMinor: '出账金额',
  reversedCount: '冲红笔数',
  reversedMinor: '冲红金额',
  netMinor: '净额',
  eventCount: '事件总数'
}

/** 金额字段要按币种格式化，笔数字段直接出整数。 */
const DRIFT_AMOUNT_FIELDS = new Set(['settledMinor', 'reversedMinor', 'netMinor'])

function driftFieldLabel(field: string): string {
  return DRIFT_FIELD_LABELS[field] ?? field
}

function driftFieldValue(field: string, value: number): string {
  if (!drift.value) {
    return String(value)
  }
  return DRIFT_AMOUNT_FIELDS.has(field) ? formatAmount(value, drift.value.currency) : String(value)
}

async function openDrift(row: SettlementMonthStatementView): Promise<void> {
  openDriftById(row.id)
}

/** 只认单号：单据行（视图行）与体检行（异常行）都从这里进同一段取数与渲染。 */
async function openDriftById(statementId: string): Promise<void> {
  if (driftLoading.value) {
    return
  }
  driftStatementId.value = statementId
  drift.value = null
  driftVisible.value = true
  driftLoading.value = true
  try {
    drift.value = await getMonthStatementDrift(statementId)
  } catch (error) {
    driftVisible.value = false
    ElMessage.error(errorMessage(error))
  } finally {
    driftLoading.value = false
  }
}

/** 关闭即清：下一次打开不闪上一份单的结论。 */
function resetDrift(): void {
  drift.value = null
  driftStatementId.value = ''
}

async function downloadMonthStatement(statementId: string): Promise<void> {
  try {
    await downloadMonthStatementCsv(statementId)
  } catch (error) {
    ElMessage.error(errorMessage(error))
  }
}

/** 月报里的批次号也能点进详情：月报只是入口，追数还是要看那一批的凭证。 */
async function openDetailById(batchId: string): Promise<void> {
  try {
    detail.value = await getSettlement(batchId)
    detailVisible.value = true
    await loadStatements(batchId)
  } catch (error) {
    ElMessage.error(errorMessage(error))
  }
}

const statements = ref<SettlementStatement[]>([])
const issuingStatement = ref(false)

function statementStatusLabel(status: string): string {
  return STATUS_LABELS[status] ?? status
}

async function loadStatements(batchId: string): Promise<void> {
  statements.value = []
  if (!['CONFIRMED', 'SETTLED', 'REVERSED'].includes(detail.value?.batch.status ?? '')) {
    return
  }
  try {
    statements.value = await listSettlementStatements(batchId)
  } catch (error) {
    ElMessage.error(errorMessage(error))
  }
}

/** 生成一份新快照：一个批次可以补发多份，旧的不会被改写。 */
async function issueStatement(): Promise<void> {
  if (!detail.value) {
    return
  }
  issuingStatement.value = true
  try {
    const created = await generateSettlementStatement(detail.value.batch.id)
    ElMessage.success(`已生成对账单 ${created.statement.id}`)
    await loadStatements(detail.value.batch.id)
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    issuingStatement.value = false
  }
}

async function downloadStatement(row: SettlementStatement): Promise<void> {
  try {
    await downloadSettlementStatementCsv(row.id)
  } catch (error) {
    ElMessage.error(errorMessage(error))
  }
}

async function confirmRow(row: Settlement): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认 ${row.id} 这批数？确认后不再接受改动，也只有确认过的批次才允许出账。`,
      '确认结算批次',
      { type: 'warning' }
    )
  } catch {
    return
  }
  actingId.value = row.id
  try {
    await confirmSettlement(row.id)
    ElMessage.success('已确认')
    await load()
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    actingId.value = ''
  }
}

/** 出账：登记资金流出，写 JE-SETTLE-<批次号> 凭证。钱由运营线下划出，这里不改金额。 */
async function settleRow(row: Settlement): Promise<void> {
  const amount = formatAmount(row.netMinor, row.currency)
  try {
    await ElMessageBox.confirm(
      `确认 ${row.id} 已线下划出 ${amount}？确认后写 JE-SETTLE 凭证（借 2201 / 贷 1101），批次进入已出账且不能作废。` +
        (row.netMinor === 0 ? '本批次净额为 0，不会产生凭证。' : ''),
      '结算出账',
      { type: 'warning' }
    )
  } catch {
    return
  }
  actingId.value = row.id
  try {
    const settled = await settleSettlement(row.id)
    ElMessage.success(
      settled.journalEntryNo ? `已出账，凭证 ${settled.journalEntryNo}` : '已出账（净额为零）'
    )
    await load()
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    actingId.value = ''
  }
}

/**
 * 冲红：已出账之后唯一的纠错路径（ADR 0095）。冲红不改历史凭证，只加一张反方向的；
 * 冲完之后同区间能重新生成批次，走正常流程再出一次正确的账。
 */
async function reverseRow(row: Settlement): Promise<void> {
  let reason = ''
  try {
    await ElMessageBox.confirm(
      `确认冲掉 ${row.id} 这笔 ${formatAmount(row.netMinor, row.currency)} 的出账？` +
        '会另写一张反向凭证（借 1101 / 贷 2201），把待结算余额还回商户；原结算凭证保留不改，' +
        '本批次进入已冲红且不能再冲。冲红后请按正确区间重新生成批次再出账。',
      '结算冲红',
      { type: 'warning' }
    )
    const result = await ElMessageBox.prompt('冲红原因（会记入审计与批次详情）', '填写冲红原因', {
      inputPlaceholder: '例如：区间选错，重新出账',
      inputValidator: (value: string) => (value && value.trim() ? true : '原因必填')
    })
    reason = result.value.trim()
  } catch {
    return
  }
  actingId.value = row.id
  try {
    const reversed = await reverseSettlement(row.id, reason)
    ElMessage.success(
      reversed.reversalEntryNo
        ? `已冲红，反向凭证 ${reversed.reversalEntryNo}`
        : '已冲红（净额为零，无凭证）'
    )
    await load()
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    actingId.value = ''
  }
}

async function voidRow(row: Settlement): Promise<void> {
  let reason = ''
  try {
    const result = await ElMessageBox.prompt('作废原因（会记入审计，明细保留）', '作废结算批次', {
      inputPlaceholder: '例如：区间选错',
      inputValidator: (value: string) => (value && value.trim() ? true : '原因必填')
    })
    reason = result.value.trim()
  } catch {
    return
  }
  actingId.value = row.id
  try {
    await voidSettlement(row.id, reason)
    ElMessage.success('已作废，凭证已释放')
    await load()
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    actingId.value = ''
  }
}

function openGenerate(): void {
  form.periodStart = ''
  form.periodEnd = ''
  generateVisible.value = true
}

async function submitGenerate(): Promise<void> {
  // 生成结算批次是平台管理员专属动作：入口按钮已按 isAdmin 隐藏，这里再挡一层，
  // 免得绕过按钮直接触发时只能看到后端的 403（ADR 0158）
  if (!auth.isAdmin) {
    return
  }
  if (!form.merchantId.trim() || !form.currency.trim() || !form.periodStart || !form.periodEnd) {
    ElMessage.warning('商户、币种与起止日都必须填写')
    return
  }
  generating.value = true
  try {
    const created = await generateSettlement({
      merchantId: form.merchantId.trim(),
      currency: form.currency.trim().toUpperCase(),
      periodStart: form.periodStart,
      periodEnd: form.periodEnd
    })
    ElMessage.success(
      `已生成 ${created.batch.id}，净额 ${created.batch.netMinor} ${created.batch.currency}`
    )
    generateVisible.value = false
    await load()
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    generating.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.negative {
  color: var(--el-color-danger);
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 20px 0 8px;
  font-weight: 600;
}

.monthly-statement-head {
  margin-top: 28px;
}

.monthly-statement-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 400;
}

/* ---- 漂移体检（ADR 0108）：四块计数 + 只列异常的表 ---- */
.version-latest {
  color: #16a34a;
  font-weight: 600;
}

.version-old {
  color: #94a3b8;
}

.scan-body {
  min-height: 120px;
}

.scan-counts {
  display: flex;
  gap: 12px;
  margin-bottom: 10px;
}

.scan-count {
  flex: 1;
  padding: 10px 14px;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.scan-count-drift {
  background: var(--el-color-warning-light-9);
}

.scan-count-gone {
  background: var(--el-color-danger-light-9);
}

.scan-count-value {
  font-size: 20px;
  font-weight: 600;
}

.scan-count-label {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.scan-scope {
  margin-bottom: 10px;
}

.batch-summary {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin: 12px 0;
  padding: 10px 14px;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  font-size: 13px;
}

.batch-created {
  color: var(--el-color-primary);
}

.batch-reused {
  color: var(--el-text-color-regular);
}

.coverage-versions {
  margin-top: 12px;
  padding-top: 8px;
  border-top: 1px dashed var(--el-border-color);
}

.drift-body {
  min-height: 96px;
}

.drift-head {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: baseline;
  margin-bottom: 10px;
}

.drift-table {
  margin-top: 10px;
}

.batch-skipped {
  color: var(--el-text-color-secondary);
}

.batch-failed {
  color: var(--el-color-danger);
}

.monthly-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}

.monthly-cards {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin: 16px 0;
}

.monthly-card {
  flex: 1 1 220px;
  padding: 14px 16px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  background: var(--el-fill-color-blank);
}

.monthly-card-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.monthly-currency {
  font-weight: 600;
  letter-spacing: 0.04em;
}

.monthly-net {
  margin: 8px 0 10px;
  font-size: 22px;
  font-weight: 600;
}

.monthly-row {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.8;
}

.negative {
  color: var(--el-color-danger);
}

.statement-hint {
  margin-top: 4px;
}
</style>
