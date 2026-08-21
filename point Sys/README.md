# 积分交易系统（Points System）

一个基于 **Spring Boot 3 + PostgreSQL** 的积分系统后端与演示前端。支持：

- 通过活动获取积分（每日签到 / 任务 / 限时活动）
- 用户之间积分转账
- 积分商城（用积分兑换商品）
- 管理后台（管理用户、活动、商品，手动调整积分）
- JWT 用户注册 / 登录 / 认证

所有余额变动都通过统一的账户服务处理，配合悲观锁 + 事务，保证「账户余额」与「流水账本」始终一致。

---

## 技术栈

| 层 | 选型 |
|---|---|
| 语言 / 运行时 | Java 17 |
| 框架 | Spring Boot 3.2（Web / Data JPA / Security / Validation） |
| 数据库 | PostgreSQL 16 |
| 认证 | JWT（jjwt 0.12） |
| 构建 | Maven（含 Maven Wrapper，无需本地安装 Maven） |
| 前端 | 原生 HTML/CSS/JS 单页演示（`src/main/resources/static`） |

---

## 前置要求

- **JDK 17**（必需，且需设置 `JAVA_HOME`）
- **PostgreSQL**：可用 Docker 一键启动，或使用已有实例
- 可选：Docker Desktop（用于快速起数据库）

> Maven 无需单独安装，项目自带 `mvnw` / `mvnw.cmd` 包装器，会自动下载对应版本。

---

## 快速开始

### 1. 启动数据库

使用 Docker（推荐）：

```bash
docker compose up -d
```

这会启动一个 PostgreSQL，库名 / 用户 / 密码均为 `points`，端口 `5432`。

或者手动创建数据库：

```sql
CREATE DATABASE points;
CREATE USER points WITH PASSWORD 'points';
GRANT ALL PRIVILEGES ON DATABASE points TO points;
```

### 2. 启动应用

Windows（PowerShell）：

```powershell
.\mvnw.cmd spring-boot:run
```

macOS / Linux：

```bash
./mvnw spring-boot:run
```

首次启动会自动建表，并初始化：

- 管理员账号：`admin / admin123`
- 4 个示例活动、4 个示例商品

### 3. 打开演示前端

浏览器访问：<http://localhost:8080/>

- 用 `admin / admin123` 登录可看到「管理后台」
- 也可自行注册普通用户，体验签到、兑换、转账

---

## 配置项

通过环境变量覆盖 `src/main/resources/application.yml` 中的默认值：

| 环境变量 | 说明 | 默认值 |
|---|---|---|
| `DB_URL` | 数据库连接 | `jdbc:postgresql://localhost:5432/points` |
| `DB_USERNAME` | 数据库用户 | `points` |
| `DB_PASSWORD` | 数据库密码 | `points` |
| `APP_JWT_SECRET` | JWT 密钥（生产必须替换，≥32 字节） | 内置示例值 |
| `APP_JWT_EXPIRATION_MS` | Token 有效期（毫秒） | `86400000`（24h） |
| `APP_ADMIN_USERNAME` | 初始管理员用户名 | `admin` |
| `APP_ADMIN_PASSWORD` | 初始管理员密码 | `admin123` |
| `APP_POINTS_BUCKET_EXPIRY_DAYS` | 每日余额桶有效期（天） | `90` |

---

## 核心概念

### 积分账户与流水

- `point_accounts`：每个用户一条，记录 `balance`（余额）、`totalEarned`、`totalSpent`，带乐观锁版本号。
- `point_transactions`：不可变账本，每次余额变动写一条，记录变动金额、变动后余额、类型、关联业务。

所有变动统一走 `AccountService`：
- `earn` 收入 / `spend` 支出 / `adminAdjust` 管理员调整 / `applyDelta` 通用变动
- 通过 `PESSIMISTIC_WRITE` 行锁串行化同一账户的并发操作，余额不足会拒绝扣减。

### 每日余额桶（Balance Bucket）与过期

为支持积分有效期，获取的积分会按「获取当天（UTC 自然日）」归集到一个 **余额桶**（`point_buckets`）：

- **分桶粒度**：按 `userId + 自然日`，当天所有来源（活动、转入、管理员发放）合并进同一个桶。
- **有效期**：每个桶自获取日起 `app.points.bucket-expiry-days`（默认 **90 天**）后过期。
- **消费顺序**：兑换、转出、管理员扣减时，按 **最早过期优先（FIFO）** 从各桶扣减 `remainingAmount`。
- **自动过期**：`BucketExpiryJob` 定时（每小时 + 启动后）扫描到期桶，把剩余作废，从余额扣除并写入一条 `EXPIRE` 流水；用户发生任意积分变动、或查询积分桶时也会先做一次「懒结算」。

核心不变式始终成立：

> `账户 balance == 该用户所有「未过期且 remaining>0」桶的剩余之和`

由此，`balance`、`point_buckets`、`point_transactions` 三者数据保持一致。

### 积分调整（Adjustment）与并发

管理员加减分同样走 `applyDelta`，与桶模型一致：**加分进「今日桶」（90 天过期）**，**减分按 FIFO 扣桶，余额不足直接拒绝**。并发安全依赖两层机制：

1. **账户悲观行锁**：`findByUserIdForUpdate` 将同一用户的所有余额变动串行化。无论是「加分 + 兑换」还是「两次并发加减」，都在账户锁上排队，不会互相覆盖，`@Version` 乐观锁作为二次保险。
2. **幂等键（Idempotency Key）**：调整接口可携带 `requestId`。由于幂等检查在**账户锁内**进行，重复提交（双击、网络重试）在前一次写入后即被拦截，直接返回既有流水，**不会重复加减**；`point_transactions.idempotencyKey` 唯一约束作为跨用户误用同键等极端情况的数据库兜底（触发时返回 `409`，客户端可安全重试）。

此外：

- **转账**按 `userId` 升序对双方账户加锁，避免 A→B 与 B→A 并发死锁。
- **建账户竞态**：并发为新用户建账户时，唯一约束保证只成功一个，另一个回滚后重读即可（配合幂等键，重试安全）。
- **库存兑换**对商品行加悲观锁扣减库存，避免超卖。

### 活动领取周期

| 周期 | 含义 |
|---|---|
| `ONCE` | 每个用户仅可领取一次 |
| `DAILY` | 每天可领取一次（按 UTC 自然日） |
| `UNLIMITED` | 不限次数 |

领取记录 `user_activity_logs` 上有 `(userId, activityId, dayBucket)` 唯一约束，配合事务防止并发重复领取。

---

## API 一览

统一响应结构：

```json
{ "success": true, "code": 200, "message": "success", "data": { } }
```

认证接口需在请求头携带：`Authorization: Bearer <token>`。

### 认证 `/api/auth`
| 方法 | 路径 | 说明 | 认证 |
|---|---|---|---|
| POST | `/api/auth/register` | 注册 | 否 |
| POST | `/api/auth/login` | 登录，返回 token | 否 |
| GET | `/api/auth/me` | 当前用户资料 + 余额 | 是 |

### 账户 `/api/account`
| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/account` | 我的账户余额 |
| GET | `/api/account/transactions?page=0&size=20` | 我的积分流水（分页） |
| GET | `/api/account/buckets` | 我的每日余额桶（含剩余与过期时间） |

### 活动（获取积分）`/api/activities`
| 方法 | 路径 | 说明 | 认证 |
|---|---|---|---|
| GET | `/api/activities/public` | 公开活动列表 | 否 |
| GET | `/api/activities` | 我的活动列表（含可领取状态） | 是 |
| POST | `/api/activities/{code}/claim` | 参与活动领取积分 | 是 |

### 转账 `/api/transfers`
| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/transfers` | 向他人转账，body：`{toUsername, amount, note}` |

### 商城 `/api/shop`
| 方法 | 路径 | 说明 | 认证 |
|---|---|---|---|
| GET | `/api/shop/products` | 商品列表 | 否 |
| POST | `/api/shop/redeem` | 兑换，body：`{productId, quantity}` | 是 |
| GET | `/api/shop/orders` | 我的兑换订单 | 是 |

### 管理后台 `/api/admin`（需 ADMIN 角色）
| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/admin/users` | 用户列表（含余额） |
| POST | `/api/admin/points/adjust` | 调整积分，body：`{userId, delta, reason, requestId?}`（`requestId` 为可选幂等键） |
| PUT | `/api/admin/users/{id}/enabled?enabled=true` | 启用 / 禁用用户 |
| GET/POST | `/api/admin/activities` | 活动列表 / 新增 |
| PUT/DELETE | `/api/admin/activities/{id}` | 更新 / 删除活动 |
| GET/POST | `/api/admin/products` | 商品列表 / 新增 |
| PUT/DELETE | `/api/admin/products/{id}` | 更新 / 删除商品 |

---

## 使用示例（curl）

```bash
# 注册
curl -X POST http://localhost:8080/api/auth/register \
  -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"123456","nickname":"Alice"}'

# 登录，拿到 token
TOKEN=$(curl -s -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"123456"}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')

# 每日签到领积分
curl -X POST http://localhost:8080/api/activities/DAILY_SIGN_IN/claim \
  -H "Authorization: Bearer $TOKEN"

# 查看余额
curl http://localhost:8080/api/account -H "Authorization: Bearer $TOKEN"
```

---

## 项目结构

```
src/main/java/com/lys/points
├── PointsApplication.java      # 启动类
├── common/                     # 统一响应、异常处理
├── config/                     # 安全配置、数据初始化
├── security/                   # JWT、过滤器、当前用户工具
├── user/                       # 用户 + 认证（注册/登录）
├── account/                    # 积分账户与流水（核心）
├── activity/                   # 活动获取积分
├── trade/                      # 积分转账
├── shop/                       # 积分商城
└── admin/                      # 管理后台
src/main/resources
├── application.yml
└── static/                     # 演示前端（index.html + assets）
```

---

## 打包部署

```bash
./mvnw clean package          # 生成 target/points-system-1.0.0.jar
java -jar target/points-system-1.0.0.jar
```

生产环境务必通过环境变量设置强随机的 `APP_JWT_SECRET`，并修改管理员默认密码。
