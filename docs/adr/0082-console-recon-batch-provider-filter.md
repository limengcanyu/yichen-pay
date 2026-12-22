# ADR 0082：控制台对账批次按渠道筛选

## 状态

已采纳（M57-4）。

## 背景

批次列表（`GET /api/console/reconciliation/batches`）只能按业务日筛（ADR 0071）。但批次的唯一键是
`(biz_date, provider)`：同一天每个启用的渠道各跑一批。多渠道环境下，运营从趋势柱点进某天看到的是
fake 与 stripe 两批混在一起，必须先肉眼扫「渠道」列才能找到自己要的那一批，点进详情才知道哪批有差异。

按日筛选解决的是「哪天」，按渠道筛选解决的是「哪个渠道那批」——两个条件乘起来才唯一确定一批。

## 决策

### 1. 新增 `provider` 等值、可选筛选，与 `bizDate` 相乘

`GET /api/console/reconciliation/batches?bizDate=YYYY-MM-DD&provider=stripe&page=&size=`。
不做区间、不做多值：`(biz_date, provider)` 已经是唯一键，加上 `bizDate` 就精确到单批；
多选要引入 `IN` 与数组参数，而渠道数量按适配器增长、目前只有 fake 与 stripe，收益为零。

### 2. 未知 provider 返回 0 条，不返回 400

与 ADR 0072 的 `status` / `diffType` 筛选一致。**渠道是数据不是枚举**：适配器可插拔，后端维护一份白名单
会让「刚接入的渠道」在控制台筛不出东西还报错。筛错了看到 `total = 0` 本身就是正确的反馈。

### 3. 条件沿用 `(CAST(:provider AS text) IS NULL OR provider = :provider)`

与 `bizDate` 同样的写法，不在 text block 后面拼 `WHERE`——ADR 0071 与 AGENTS 里记过两次「少一个空格变成
`FROM xWHERE` / `:merchantIdGROUP`」的坑。商户视角（`listMerchantReconBatches`）本来就有 `JOIN` 与
`WHERE`，把同一段条件追加进去，`COUNT` 与明细两条 SQL 一起改（计数与明细口径不一致会让分页错位）。

### 4. 不新增索引

`recon_batch` 上有 `uk_recon_batch (biz_date, provider)`，带 `bizDate` 时走索引前缀，不带时全表扫；
`provider` 基数极低（当前 2），单列索引的选择性不足以抵消维护成本。行数按「天 × 渠道」增长，量级远小于
`recon_item`。

### 5. 前端用输入框而不是渠道下拉，筛选状态进地址栏

不新增「渠道候选」端点：真正动态的是「哪些渠道跑过对账」，为一个输入框加一个 `DISTINCT provider` 端点
不值得（同 ADR 0081 对处理人筛选的取舍）。筛选条的输入框本身显示当前渠道，不额外挂一个同值 tag——两者会
重复，且关掉 tag 还得回写输入框；业务日仍保留 tag，因为它是从趋势柱点出来的，需要一条可关闭的痕迹。
`provider` 与 `bizDate` 一起写进 `?bizDate=&provider=`，刷新与分享能复现同一视角；切换渠道重置到第 1 页。

## 不做

- **不做批次状态筛选**：`recon_batch` 只有 `COMPLETED` / `FAILED`，运营关心的是差异，差异已有列与趋势；
  为一个几乎恒为 `COMPLETED` 的列加筛选只会制造噪音。
- **不做趋势端点按渠道切片**：按日趋势的用途是「整体健康度」，按渠道切会让柱高不可比，也把
  「一天跑了几个批次」这个信息拆散。要下钻到单渠道，走列表筛选。
- **不做跨天按渠道聚合**：「stripe 最近 30 天对平情况」属于报表需求，不是列表筛选；需要时另开端点。

## 后果

- 运营能直接定位「今天 stripe 那批」，不必先扫渠道列；控制台筛选栏出现时同时给出业务日与渠道两个 tag，
  一眼看出当前视角。
- 计数与明细两条 SQL 必须同步加条件，漏一条会让总条数与列表不一致（集成测试覆盖）。
- 已知限制：渠道名大小写敏感（`stripe` ≠ `Stripe`），与库里的 `provider` 取值口径一致，不做归一化。
