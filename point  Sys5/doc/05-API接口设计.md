# 05 · API 接口设计

> 关联文档：[01 需求](./01-需求规格说明书.md) · [03 领域模型](./03-领域模型与记账模型设计.md) · [06 核心流程](./06-核心流程与状态机.md)

---

## 1. 接口分组

| 分组 | 前缀 | 鉴权 | 使用者 |
| --- | --- | --- | --- |
| 开放接口 | `/openapi/v1` | HMAC-SHA256 签名 | 上游业务系统 |
| 管理接口 | `/admin/v1` | JWT + RBAC | 运营后台 |
| 内部接口 | `/internal/v1` | 内网 + IP 白名单 | 运维、健康检查 |

## 2. 通用约定

### 2.1 统一响应结构

```json
{
  "code": "SUCCESS",
  "message": "成功",
  "data": { },
  "traceId": "4f2a8c1e9b7d3a56",
  "timestamp": 1755705600000
}
```

`code` 为 `SUCCESS` 表示成功，其余均为失败。HTTP 状态码与 `code` 配合使用：业务失败返回 200 + 错误码的做法会让调用方的监控失效，这里坚持用正确的 HTTP 语义。

### 2.2 HTTP 状态码

| 状态码 | 含义 |
| --- | --- |
| 200 | 成功 |
| 400 | 参数错误、业务规则拒绝（余额不足等） |
| 401 | 签名/令牌无效 |
| 403 | 无权限、接入方被禁用、IP 不在白名单 |
| 404 | 资源不存在（账户、流水、冻结单） |
| 409 | 幂等冲突（同键不同参、首次请求处理中） |
| 429 | 触发限流 |
| 500 | 服务内部错误 |
| 503 | 依赖不可用、系统降级中 |

### 2.3 开放接口的请求头

| 头 | 必填 | 说明 |
| --- | --- | --- |
| `X-App-Id` | 是 | 接入方标识 |
| `X-Timestamp` | 是 | 请求时间戳（毫秒），与服务端时间偏差超过 5 分钟拒绝 |
| `X-Nonce` | 是 | 随机串，5 分钟内不可重复 |
| `X-Signature` | 是 | HMAC-SHA256 签名 |
| `X-Idempotency-Key` | 写接口必填 | 幂等键，接入方保证在 `(app_id, 场景)` 内唯一 |
| `X-Trace-Id` | 否 | 调用方链路 ID，缺失时服务端生成 |
| `Content-Type` | 是 | `application/json` |

**签名算法**：

```
待签名串 = HTTP方法 + "\n"
        + 请求路径 + "\n"
        + X-Timestamp + "\n"
        + X-Nonce + "\n"
        + SHA256(请求体)          // GET 请求体为空串

X-Signature = Base64(HMAC-SHA256(待签名串, app_secret))
```

把方法与路径纳入签名，是为了防止把一个合法的签名请求体重放到另一个接口上（比如把「发放 100」的签名转投到某个参数结构相同的接口）。`X-Nonce` 防重放，服务端用 Redis 记录 5 分钟内已使用的 nonce。

### 2.4 幂等约定

| 情形 | 行为 |
| --- | --- |
| 首次请求 | 正常执行，记录结果 |
| 重复请求，参数相同，首次已成功 | 返回首次的完整响应，`data.idempotent = true` |
| 重复请求，参数相同，首次已失败 | 返回首次的错误码（不重新执行） |
| 重复请求，参数不同 | 409 `IDEMPOTENCY_KEY_CONFLICT` |
| 重复请求，首次仍在处理中 | 409 `IDEMPOTENCY_PROCESSING`，建议 1 秒后重试 |

**参数相同的判定**：对请求体中的关键业务字段（用户、金额、类型、业务单号）计算 SHA-256，与首次记录的 `request_hash` 比对。备注、描述等非关键字段不参与计算，避免调用方改个文案就触发冲突。

### 2.5 金额与时间

- 所有金额为整数（`long`），单位是积分的最小单位 1，不接受小数。
- 所有时间为 ISO-8601 带时区格式，如 `2026-08-21T10:30:00+08:00`。响应中统一返回 UTC 偏移。
- 永不过期在响应中表示为 `"expireAt": null`（内部哨兵值 `9999-12-31` 不对外暴露）。

## 3. 开放接口

### 3.1 查询账户余额

```
GET /openapi/v1/accounts/{userId}?pointType=GENERAL&consistency=STRONG
```

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `userId` | path | 是 | 用户标识 |
| `pointType` | query | 否 | 积分类型，默认 `GENERAL` |
| `consistency` | query | 否 | `STRONG`（默认，先结算过期再返回）/ `EVENTUAL`（读缓存，不结算） |

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "userId": "U10001",
    "pointType": "GENERAL",
    "totalBalance": 700,
    "availableBalance": 100,
    "frozenBalance": 600,
    "totalEarned": 1200,
    "totalConsumed": 500,
    "totalExpired": 0,
    "status": "NORMAL",
    "consistency": "STRONG",
    "settledAt": "2026-08-21T10:30:00Z"
  }
}
```

账户不存在时返回全零余额而不是 404。原因是「用户没有积分」和「用户账户没开」在业务上是同一件事，让调用方去区分这两者没有价值，反而会导致每个调用方都要写一遍 404 处理逻辑。

### 3.2 查询积分桶

```
GET /openapi/v1/accounts/{userId}/buckets?pointType=GENERAL&includeExpired=false
```

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "userId": "U10001",
    "buckets": [
      {
        "bucketId": 88,
        "bucketDate": "2026-08-21",
        "expireAt": "2026-09-20T15:59:59Z",
        "earnedAmount": 500,
        "availableAmount": 0,
        "frozenAmount": 500,
        "consumedAmount": 0,
        "expiredAmount": 0,
        "status": "ACTIVE"
      },
      {
        "bucketId": 89,
        "bucketDate": "2026-08-21",
        "expireAt": null,
        "earnedAmount": 200,
        "availableAmount": 100,
        "frozenAmount": 100,
        "consumedAmount": 0,
        "expiredAmount": 0,
        "status": "ACTIVE"
      }
    ]
  }
}
```

按 FEFO 顺序返回，调用方可以直接用来展示「即将过期的积分」。

### 3.3 查询即将过期积分

```
GET /openapi/v1/accounts/{userId}/expiring?days=7&pointType=GENERAL
```

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "userId": "U10001",
    "days": 7,
    "expiringAmount": 500,
    "details": [
      { "expireAt": "2026-08-25T15:59:59Z", "amount": 300 },
      { "expireAt": "2026-08-27T15:59:59Z", "amount": 200 }
    ]
  }
}
```

供上游做过期提醒。提醒的触达（推送、短信）由上游负责，积分服务只提供数据。

### 3.4 发放积分

```
POST /openapi/v1/points/earn
```

**请求**

```json
{
  "userId": "U10001",
  "pointType": "GENERAL",
  "amount": 500,
  "expireStrategy": "DAYS",
  "expireDays": 30,
  "bizType": "ACTIVITY",
  "bizNo": "ACT202608210001",
  "remark": "签到奖励"
}
```

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `userId` | string | 是 | 用户标识 |
| `pointType` | string | 否 | 默认 `GENERAL` |
| `amount` | long | 是 | 发放金额，正整数，上限见配置 |
| `expireStrategy` | enum | 否 | `DAYS` 按天数 / `FIXED` 指定时刻 / `NEVER` 永不过期。默认取接入方配置 |
| `expireDays` | int | 条件 | `expireStrategy=DAYS` 时必填 |
| `expireAt` | string | 条件 | `expireStrategy=FIXED` 时必填，必须晚于当前时间 |
| `bizType` | string | 是 | 业务类型 |
| `bizNo` | string | 是 | 业务单号 |
| `remark` | string | 否 | 备注，≤ 255 字符 |

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "txnNo": "PT2026082100000000000001",
    "userId": "U10001",
    "amount": 500,
    "bucketId": 88,
    "expireAt": "2026-09-20T15:59:59Z",
    "totalBalance": 700,
    "availableBalance": 700,
    "frozenBalance": 0,
    "idempotent": false
  }
}
```

### 3.5 扣减积分

```
POST /openapi/v1/points/consume
```

**请求**

```json
{
  "userId": "U10001",
  "pointType": "GENERAL",
  "amount": 300,
  "bizType": "ORDER",
  "bizNo": "SO202608210001",
  "remark": "订单抵扣"
}
```

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "txnNo": "PT2026082100000000000002",
    "userId": "U10001",
    "amount": 300,
    "entries": [
      { "bucketId": 85, "amount": 120, "expireAt": "2026-09-01T15:59:59Z" },
      { "bucketId": 88, "amount": 180, "expireAt": "2026-09-20T15:59:59Z" }
    ],
    "totalBalance": 400,
    "availableBalance": 400,
    "frozenBalance": 0,
    "idempotent": false
  }
}
```

**余额不足**（HTTP 400）

```json
{
  "code": "INSUFFICIENT_BALANCE",
  "message": "可用余额不足",
  "data": {
    "required": 300,
    "availableBalance": 180,
    "shortage": 120
  }
}
```

错误响应里带上缺口金额，调用方可以直接展示「还差 120 积分」，不必再发一次查询请求。

### 3.6 冻结积分

```
POST /openapi/v1/points/freeze
```

**请求**

```json
{
  "userId": "U10001",
  "pointType": "GENERAL",
  "amount": 600,
  "bizType": "ORDER",
  "bizNo": "SO202608210001",
  "timeoutMinutes": 30,
  "remark": "下单预占"
}
```

`timeoutMinutes` 为 0 表示不超时（需要接入方自己保证最终会确认或释放）。默认取接入方配置（默认 30 分钟）。

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "freezeNo": "FZ2026082100000000000001",
    "txnNo": "PT2026082100000000000003",
    "userId": "U10001",
    "amount": 600,
    "status": "FROZEN",
    "timeoutAt": "2026-08-21T11:00:00Z",
    "entries": [
      { "bucketId": 88, "amount": 500 },
      { "bucketId": 89, "amount": 100 }
    ],
    "totalBalance": 700,
    "availableBalance": 100,
    "frozenBalance": 600,
    "idempotent": false
  }
}
```

同一 `(bizType, bizNo)` 重复冻结会返回已有的冻结单（`idempotent: true`），这是由 `uk_freeze_biz` 唯一约束保证的，即使调用方忘了传幂等键也不会重复冻结。

### 3.7 确认扣减

```
POST /openapi/v1/points/freeze/{freezeNo}/confirm
```

**请求**

```json
{
  "amount": 400,
  "remark": "支付成功"
}
```

`amount` 缺省时表示全额确认。小于冻结额时，剩余部分自动释放。

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "freezeNo": "FZ2026082100000000000001",
    "settleTxnNo": "PT2026082100000000000004",
    "releaseTxnNo": "PT2026082100000000000005",
    "confirmedAmount": 400,
    "releasedAmount": 200,
    "expiredAmount": 0,
    "status": "CONFIRMED",
    "totalBalance": 300,
    "availableBalance": 300,
    "frozenBalance": 0,
    "idempotent": false
  }
}
```

`expiredAmount` 表示释放时发现原桶已过期、因而作废的金额（见 [03 文档](./03-领域模型与记账模型设计.md) 第 5.3 节）。调用方如果关心这个数值（比如要给用户提示），可以据此处理。

### 3.8 释放冻结

```
POST /openapi/v1/points/freeze/{freezeNo}/release
```

**请求**

```json
{
  "remark": "订单取消"
}
```

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "freezeNo": "FZ2026082100000000000001",
    "txnNo": "PT2026082100000000000006",
    "releasedAmount": 560,
    "expiredAmount": 40,
    "status": "RELEASED",
    "totalBalance": 660,
    "availableBalance": 660,
    "frozenBalance": 0,
    "idempotent": false
  }
}
```

例子里 600 分冻结中有 40 分来自已过期的桶，释放时这部分不退回可用余额，直接计为过期。

### 3.9 查询冻结单

```
GET /openapi/v1/points/freeze/{freezeNo}
GET /openapi/v1/points/freeze?bizType=ORDER&bizNo=SO202608210001
```

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "freezeNo": "FZ2026082100000000000001",
    "userId": "U10001",
    "amount": 600,
    "confirmedAmount": 400,
    "releasedAmount": 200,
    "expiredAmount": 0,
    "status": "CONFIRMED",
    "bizType": "ORDER",
    "bizNo": "SO202608210001",
    "timeoutAt": "2026-08-21T11:00:00Z",
    "createdAt": "2026-08-21T10:30:00Z",
    "finishedAt": "2026-08-21T10:45:00Z"
  }
}
```

### 3.10 冲正

```
POST /openapi/v1/points/reversal
```

**请求**

```json
{
  "originalTxnNo": "PT2026082100000000000004",
  "amount": 400,
  "reason": "订单退款",
  "remark": "用户申请全额退款"
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `originalTxnNo` | 是 | 被冲正的原流水号 |
| `amount` | 否 | 冲正金额，缺省表示全额冲正剩余部分 |
| `reason` | 是 | 冲正原因，会记入流水 |

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "txnNo": "PT2026082100000000000007",
    "originalTxnNo": "PT2026082100000000000004",
    "amount": 400,
    "originalAmount": 400,
    "totalReversedAmount": 400,
    "reversibleAmount": 0,
    "entries": [
      { "bucketId": 88, "amount": 400, "expireAt": "2026-09-20T15:59:59Z" }
    ],
    "totalBalance": 700,
    "availableBalance": 700,
    "frozenBalance": 0,
    "idempotent": false
  }
}
```

`reversibleAmount` 是这笔原流水还能再冲正多少，方便调用方判断是否还能继续退。

**原桶已过期，策略为 REJECT**（HTTP 400）

```json
{
  "code": "REVERSAL_BUCKET_EXPIRED",
  "message": "原积分桶已过期，无法退回",
  "data": {
    "originalTxnNo": "PT2026082100000000000004",
    "requestedAmount": 400,
    "reversibleAmount": 150,
    "expiredBuckets": [
      { "bucketId": 85, "amount": 250, "expiredAt": "2026-09-01T15:59:59Z" }
    ],
    "suggestion": "可冲正 150，剩余 250 需通过运营后台人工补偿"
  }
}
```

错误响应里给出可冲正上限和具体是哪个桶过期了，调用方能据此决定是「部分冲正 + 走人工」还是「整单转人工」，而不是只拿到一句「失败」。

### 3.11 查询流水

```
GET /openapi/v1/points/transactions?userId=U10001&pointType=GENERAL
    &txnTypes=EARN,CONSUME&startTime=2026-08-01T00:00:00Z&endTime=2026-08-31T23:59:59Z
    &cursor=eyJpZCI6MTIzfQ&size=20
```

用游标分页而非 `offset`。流水表数据量大且持续写入，`offset` 分页在深翻时性能急剧下降，且会因为期间的新写入导致重复或遗漏。游标值是 `(created_at, id)` 的 Base64 编码。

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "list": [
      {
        "txnNo": "PT2026082100000000000004",
        "txnType": "SETTLE",
        "direction": "OUT",
        "amount": 400,
        "reversedAmount": 400,
        "balanceAfter": 300,
        "bizType": "ORDER",
        "bizNo": "SO202608210001",
        "remark": "支付成功",
        "createdAt": "2026-08-21T10:45:00Z"
      }
    ],
    "nextCursor": "eyJpZCI6MTAwfQ",
    "hasMore": true
  }
}
```

### 3.12 查询流水明细

```
GET /openapi/v1/points/transactions/{txnNo}/entries
```

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "txnNo": "PT2026082100000000000002",
    "txnType": "CONSUME",
    "amount": 300,
    "entries": [
      { "bucketId": 85, "entryType": "DEBIT", "amount": 120, "bucketExpireAt": "2026-09-01T15:59:59Z" },
      { "bucketId": 88, "entryType": "DEBIT", "amount": 180, "bucketExpireAt": "2026-09-20T15:59:59Z" }
    ]
  }
}
```

### 3.13 批量发放（P2）

```
POST /openapi/v1/points/earn/batch
```

**请求**

```json
{
  "bizType": "ACTIVITY",
  "bizNo": "ACT202608210001",
  "expireStrategy": "DAYS",
  "expireDays": 30,
  "items": [
    { "userId": "U10001", "amount": 100, "subBizNo": "ACT202608210001-U10001" },
    { "userId": "U10002", "amount": 200, "subBizNo": "ACT202608210001-U10002" }
  ]
}
```

单次最多 500 条。每条独立事务，部分失败不影响其他条目。`subBizNo` 是单条的幂等标识。

**响应**（HTTP 200，即使部分失败）

```json
{
  "code": "SUCCESS",
  "data": {
    "total": 2,
    "successCount": 1,
    "failedCount": 1,
    "results": [
      { "userId": "U10001", "success": true, "txnNo": "PT2026082100000000000008" },
      { "userId": "U10002", "success": false, "code": "ACCOUNT_FROZEN", "message": "账户已被冻结" }
    ]
  }
}
```

## 4. 管理接口

管理接口一律需要 JWT，并按 [04 文档](./04-数据库设计.md) 第 5.4 节的角色做权限校验。所有写操作自动记录审计日志。

| 接口 | 方法 | 最低角色 | 说明 |
| --- | --- | --- | --- |
| `/admin/v1/auth/login` | POST | — | 登录获取 JWT |
| `/admin/v1/accounts` | GET | VIEWER | 账户列表，支持按 appId/userId 检索 |
| `/admin/v1/accounts/{accountId}` | GET | VIEWER | 账户详情（余额 + 桶列表） |
| `/admin/v1/accounts/{accountId}/transactions` | GET | VIEWER | 流水查询 |
| `/admin/v1/accounts/{accountId}/status` | PUT | OPERATOR | 冻结/解冻账户（风控） |
| `/admin/v1/points/adjust` | POST | OPERATOR | 人工调整积分 |
| `/admin/v1/points/adjust/{id}/approve` | POST | SUPER_ADMIN | 审批大额调整 |
| `/admin/v1/recon/tasks` | GET | AUDITOR | 对账任务列表 |
| `/admin/v1/recon/tasks/{id}/diffs` | GET | AUDITOR | 差异明细 |
| `/admin/v1/recon/trigger` | POST | AUDITOR | 手动触发对账 |
| `/admin/v1/recon/diffs/{id}/handle` | POST | AUDITOR | 标记差异已处理 |
| `/admin/v1/recon/repair/{accountId}` | POST | SUPER_ADMIN | 以流水为准重算修复 |
| `/admin/v1/audit/logs` | GET | AUDITOR | 审计日志查询 |
| `/admin/v1/apps` | GET/POST/PUT | SUPER_ADMIN | 接入方管理 |
| `/admin/v1/apps/{appId}/rotate-secret` | POST | SUPER_ADMIN | 密钥轮换 |

### 4.1 人工调整积分

```
POST /admin/v1/points/adjust
```

**请求**

```json
{
  "appId": "shop",
  "userId": "U10001",
  "pointType": "GENERAL",
  "direction": "IN",
  "amount": 100,
  "expireStrategy": "DAYS",
  "expireDays": 30,
  "reason": "COMPENSATION",
  "remark": "工单#12345，活动配置错误导致少发，人工补发",
  "confirmToken": "a1b2c3d4"
}
```

| 字段 | 说明 |
| --- | --- |
| `direction` | `IN` 增加 / `OUT` 扣减 |
| `reason` | 枚举：`COMPENSATION` 补偿 / `CORRECTION` 纠错 / `PENALTY` 处罚 / `TEST` 测试 / `OTHER` 其他 |
| `remark` | 必填，≥ 10 字符，要求写明工单号或依据 |
| `confirmToken` | 二次确认令牌，由预检接口 `POST /admin/v1/points/adjust/precheck` 返回，有效期 5 分钟 |

**二次确认的设计意图**：人工调整是唯一能凭空产生或销毁积分的入口，也是最容易被误操作和滥用的地方。预检接口返回调整前后的余额对比和一个短时效令牌，操作者必须在前端看到影响后再提交，杜绝「填错一个零直接提交」。

超过阈值（默认 10000）的调整返回 `PENDING_APPROVAL`，需要 `SUPER_ADMIN` 审批后才实际记账。

**响应**

```json
{
  "code": "SUCCESS",
  "data": {
    "adjustId": 5001,
    "status": "COMPLETED",
    "txnNo": "PT2026082100000000000009",
    "beforeBalance": 300,
    "afterBalance": 400
  }
}
```

### 4.2 对账差异处理

```
POST /admin/v1/recon/diffs/{id}/handle
```

```json
{
  "handleStatus": "RESOLVED",
  "handleRemark": "定位为 2026-08-20 冻结释放的并发缺陷，已通过 repair 工具重算修复，代码修复见 PR#123"
}
```

### 4.3 数据修复

```
POST /admin/v1/recon/repair/{accountId}
```

```json
{
  "dryRun": true,
  "reason": "对账差异 #8801 修复",
  "confirmToken": "e5f6g7h8"
}
```

`dryRun: true` 时只输出重算结果与差异对比，不写库。确认无误后再以 `dryRun: false` 执行。执行时会暂停该账户的写入（通过账户行锁），全程记审计日志。

## 5. 内部接口

| 接口 | 说明 |
| --- | --- |
| `GET /internal/v1/health` | 健康检查（Actuator `/actuator/health`） |
| `GET /internal/v1/metrics` | Prometheus 指标（Actuator `/actuator/prometheus`） |
| `POST /internal/v1/jobs/{jobName}/trigger` | 手动触发定时任务（过期、对账、超时释放） |
| `GET /internal/v1/jobs` | 任务执行状态 |

内部接口只监听内网端口，不经过网关暴露。

## 6. 错误码

### 6.1 通用

| 错误码 | HTTP | 说明 |
| --- | --- | --- |
| `SUCCESS` | 200 | 成功 |
| `INVALID_PARAMETER` | 400 | 参数校验失败 |
| `UNAUTHORIZED` | 401 | 签名或令牌无效 |
| `SIGNATURE_EXPIRED` | 401 | 请求时间戳超出允许偏差 |
| `NONCE_REUSED` | 401 | Nonce 重复使用 |
| `FORBIDDEN` | 403 | 无权限 |
| `APP_DISABLED` | 403 | 接入方已禁用 |
| `IP_NOT_ALLOWED` | 403 | IP 不在白名单 |
| `RESOURCE_NOT_FOUND` | 404 | 资源不存在 |
| `RATE_LIMITED` | 429 | 触发限流 |
| `INTERNAL_ERROR` | 500 | 服务内部错误 |
| `SERVICE_UNAVAILABLE` | 503 | 服务不可用 |

### 6.2 幂等

| 错误码 | HTTP | 说明 |
| --- | --- | --- |
| `IDEMPOTENCY_KEY_REQUIRED` | 400 | 写接口缺少幂等键 |
| `IDEMPOTENCY_KEY_CONFLICT` | 409 | 同键不同参 |
| `IDEMPOTENCY_PROCESSING` | 409 | 首次请求处理中，请稍后重试 |

### 6.3 账户与余额

| 错误码 | HTTP | 说明 |
| --- | --- | --- |
| `ACCOUNT_NOT_FOUND` | 404 | 账户不存在（仅冻结/扣减等要求账户存在的操作） |
| `ACCOUNT_FROZEN` | 403 | 账户被风控封禁，拒绝扣减与冻结 |
| `ACCOUNT_CLOSED` | 403 | 账户已注销 |
| `INSUFFICIENT_BALANCE` | 400 | 可用余额不足 |
| `AMOUNT_EXCEED_LIMIT` | 400 | 金额超过单笔上限 |
| `AMOUNT_INVALID` | 400 | 金额非正整数 |
| `ACCOUNT_LOCK_TIMEOUT` | 503 | 账户锁等待超时，建议重试 |

### 6.4 冻结

| 错误码 | HTTP | 说明 |
| --- | --- | --- |
| `FREEZE_ORDER_NOT_FOUND` | 404 | 冻结单不存在 |
| `FREEZE_ORDER_FINISHED` | 400 | 冻结单已是终态，不可再操作 |
| `CONFIRM_AMOUNT_EXCEED` | 400 | 确认金额超过冻结金额 |
| `FREEZE_BIZ_NO_DUPLICATED` | 409 | 业务单号已存在冻结单且参数不同 |

### 6.5 冲正

| 错误码 | HTTP | 说明 |
| --- | --- | --- |
| `ORIGINAL_TXN_NOT_FOUND` | 404 | 原流水不存在 |
| `TXN_TYPE_NOT_REVERSIBLE` | 400 | 该类型流水不支持冲正（冻结/解冻/过期/冲正） |
| `REVERSAL_AMOUNT_EXCEED` | 400 | 冲正金额超过可冲正余额 |
| `REVERSAL_BUCKET_EXPIRED` | 400 | 原桶已过期，`REJECT` 策略下拒绝 |
| `REVERSAL_INSUFFICIENT` | 400 | 原桶可用不足以扣回 |
| `TXN_ARCHIVED` | 400 | 原流水已归档，无法冲正 |

### 6.6 管理端

| 错误码 | HTTP | 说明 |
| --- | --- | --- |
| `CONFIRM_TOKEN_INVALID` | 400 | 二次确认令牌无效或已过期 |
| `ADJUST_PENDING_APPROVAL` | 200 | 调整已提交，等待审批（非错误，`data.status = PENDING_APPROVAL`） |
| `APPROVAL_NOT_ALLOWED` | 403 | 不能审批自己提交的调整 |
| `REPAIR_REQUIRES_DRYRUN` | 400 | 修复前必须先执行 dryRun |

## 7. 限流

| 维度 | 默认限额 | 超限行为 |
| --- | --- | --- |
| 接入方总量 | 2000 QPS | 429 |
| 接入方单接口 | 1000 QPS | 429 |
| 单账户写操作 | 20 QPS | 429 |
| 管理端单账号 | 10 QPS | 429 |

限流用 Redis 滑动窗口实现，限额按接入方在 `pt_app_config` 中可覆盖。

**单账户限流的作用**：防止某个上游的重试风暴把某个账户的行锁打满，进而拖慢整个数据库连接池。这是一个保护性措施，正常业务不会触及。

## 8. 接入指引

### 8.1 典型接入流程

```
1. 申请 app_id 与 app_secret（运营后台创建，走审批）
2. 配置 IP 白名单
3. 在测试环境完成联调，重点验证幂等重试与失败处理
4. 压测确认容量
5. 生产灰度：先放开只读接口，再逐步放开写接口
```

### 8.2 调用方必须遵守的约定

| 约定 | 原因 |
| --- | --- |
| 每次写请求必须带幂等键，且键要能从业务上下文稳定推导出来（如订单号） | 用随机 UUID 做幂等键等于没有幂等——重试时会生成新的键 |
| 超时后必须重试，不能当作失败处理 | 超时时记账可能已成功，直接判失败会导致账实不符 |
| 重试时使用完全相同的幂等键和参数 | 参数变了会触发 409 |
| 收到 409 `IDEMPOTENCY_PROCESSING` 时退避重试，不要立即重试 | 首次请求正在执行，立即重试只会继续冲突 |
| 冻结后必须有确认或释放的兜底逻辑 | 虽然有超时自动释放，但依赖它意味着积分会被无谓占用 30 分钟 |
| 不要用查询接口的返回值做扣减前的余额校验后再扣 | 查询与扣减之间余额可能变化；直接扣减，让服务端在锁内判断 |

最后一条尤其重要。「先查余额够不够，够了再扣」是一个典型的 check-then-act 竞态，正确做法是直接调用扣减接口，余额不足时服务端会在锁保护下返回 `INSUFFICIENT_BALANCE` 并附带缺口金额。

## 9. 版本与兼容

- 路径中带版本号 `/v1`，破坏性变更升级到 `/v2`，两个版本并行至少 6 个月。
- 兼容性变更（新增可选字段、新增错误码）不升版本，但要在接口文档变更日志中记录。
- 响应结构只增不减：字段一旦发布就不能删除或改变语义，废弃字段保留并标注 `@Deprecated`。
- 接口文档由 springdoc 从代码注解自动生成，与本文档保持一致；不一致时以本文档为准并修正代码注解。
