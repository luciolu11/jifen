# 积分系统 Flow 全景 + 记账模型评审

> 本文档由评审 canvas `points-system-flows-review.canvas.tsx` 导出。
> 上半部分是全系统 9 条 flow 的入口 / 锁 / 产物对照与写侧汇聚图；下半部分是记账模型对比与 `applyDelta` 数据流、FEFO 消费说明。

## 概览

| 指标 | 取值 |
|---|---|
| 系统 Flow 总数 | 9 条 |
| 写侧（汇入 applyDelta） | 5 条 |
| 记账模型 | 账本 + 按日 Lot |
| 消费顺序 | FEFO |

---

## 一、Flow 全景对照

写侧 5 条（含系统触发的结算）全部经 `applyDelta` 串行化；其余为安全 / 配置 / 只读 / 启动流。

| Flow | 类别 | 入口 Entry | 锁 / 并发控制 | 产物 Output |
|---|---|---|---|---|
| 获取积分 Earn | 写·积分 | `POST /activities/{code}/claim` | 账户悲观锁 + 领取唯一约束 | 当日桶 + EARN 流水 |
| 转账 Transfer | 写·积分 | `POST /transfers` | 双账户按 id 升序悲观锁 | 双向入/扣桶 + 2 条流水 |
| 兑换 Redeem | 写·积分 | `POST /shop/redeem` | 商品行锁 + 账户悲观锁 | 扣库存 + 订单 + SHOP 流水 |
| 调整 Adjustment | 写·积分 | `POST /admin/points/adjust` | 账户悲观锁 + 幂等键 | 桶± + ADMIN_ADJUST 流水 |
| 结算/到期 Settlement | 写·系统 | `BucketExpiryJob` 定时 / 懒结算 | 账户悲观锁 | 作废到期桶 + EXPIRE 流水 |
| 认证 Auth | 安全 | `/auth/register · login · me` | 无状态 JWT（无锁） | 用户 + 账户 + JWT |
| 后台配置 Config | 配置 | `/admin/activities · products · users` | 事务 | 活动 / 商品 / 用户状态 |
| 查询 Query | 只读 | `/account · transactions · buckets · orders` | 只读事务 | —（读取） |
| 初始化 Bootstrap | 启动 | `DataInitializer` | 启动单次 | 管理员 + 示例活动/商品 |

### 写侧汇聚：一切积分变动收敛到 applyDelta

4 条主动写 + 1 条定时结算，最终扇出到三张表。

```mermaid
flowchart TD
  earn[获取积分<br/>claim] --> apply[applyDelta<br/>账户悲观锁]
  transfer[转账<br/>/transfers] --> apply
  redeem[兑换<br/>/shop/redeem] --> apply
  adjust[调整<br/>/admin/points/adjust] --> apply
  apply --> acc[(PointAccount<br/>余额 + @Version)]
  apply --> buk[(PointBucket<br/>每日桶)]
  apply --> led[(PointTransaction<br/>流水账本)]
  job[BucketExpiryJob<br/>定时] -.-> settle[settleExpiry<br/>到期作废]
  settle -.-> acc
  settle -.-> buk
  settle -.-> led
```

---

## 二、四种记账 / 调整模型

「本系统」列：核心 = 主要建模方式；部分 = 同时采用；未用 = 当前未采用。

| 模型 | 有效期 | 审计能力 | 消费顺序 | 复杂度 | 本系统 |
|---|:--:|:--:|---|:--:|:--:|
| 余额快照 (Balance) | 否 | 弱 | N/A | 低 | 未用 |
| 账本 / 流水 (Ledger) | 否 | 强 | N/A | 中 | **部分** |
| 批次 / Lot (Bucket) | 是 | 强 | FIFO / LIFO / FEFO | 中高 | **核心** |
| 冲正 / 引用反转 | 依赖批次 | 强 | 指定批次反转 | 高 | 未用 |

本系统 = 账本（`point_transactions`）+ 批次（`point_buckets`，按自然日）+ 缓存余额（`point_accounts.balance`）。

---

## 三、当前是「按日桶」而非「纯 Lot」

| 维度 | 当前（按日桶） | 纯 Lot（按笔批次） |
|---|---|---|
| 分批粒度 | 同一天所有来源合并成 1 批 | 每笔 earn/adjust 各 1 批 |
| 加分调整 | 并入当日桶，继承当天过期 | 可为该笔设独立过期 |
| 来源追溯 | 桶层不含来源，靠流水追溯 | 批次自带来源，天然可分维度 |
| 精确反转 | 无法定位到「那一笔」批次 | 可反转指定批次 |
| 表规模 | 每人每天最多 1 行，紧凑 | 行数随交易量线性增长 |

---

## 四、余额变动数据流（applyDelta 明细）

```mermaid
flowchart TD
  req[变动请求<br/>earn / spend / adjust / transfer] --> apply[applyDelta<br/>唯一变更入口]
  apply --> lock[账户悲观行锁<br/>findByUserIdForUpdate]
  lock --> idem[幂等检查<br/>findByIdempotencyKey]
  idem --> expire[结算到期桶<br/>settleExpiry · FEFO]
  expire --> decide{delta 正负?}
  decide -->|加分 +| credit[creditToDailyBucket<br/>并入当日桶]
  decide -->|扣分 -| consume[consumeFifo<br/>FEFO 扣桶]
  credit --> balance[更新余额<br/>PointAccount · @Version]
  consume --> balance
  balance --> ledger[(写入流水<br/>point_transactions)]
  job[BucketExpiryJob<br/>每小时] -.定时到期结算.-> expire
```

---

## 五、FEFO 消费顺序模拟

示例桶（可用合计 380）：

| 桶（获取日） | 过期日 | 原剩余 |
|---|---|--:|
| 2026-08-10 | 2026-11-08 | 100 |
| 2026-08-15 | 2026-11-13 | 80 |
| 2026-08-20 | 2026-11-18 | 200 |

**花费 120 的扣减过程**（从最早过期的 08-10 起）：

| 桶（获取日） | 过期日 | 原剩余 | 本次扣减 | 扣后剩余 |
|---|---|--:|--:|--:|
| 2026-08-10 | 2026-11-08 | 100 | 100 | 0 |
| 2026-08-15 | 2026-11-13 | 80 | 20 | 60 |
| 2026-08-20 | 2026-11-18 | 200 | — | 200 |

> 若花费超过可用合计，系统在余额校验处直接拒绝（扣分不足即报错）。

---

## 六、关键不变式

```
balance == Σ(未过期且 remaining>0 的桶剩余)
```

由账户悲观锁保证串行化，`balance`、`point_buckets`、`point_transactions` 三者始终一致。
