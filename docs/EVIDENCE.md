# MirrorAgent 工程证据映射

> 本文把项目描述映射到公开代码、测试和 CI 证据。公开仓库采用整理后的发布历史，不提供逐步开发过程。

## 1. 业务接口

| 业务模块 | 公开入口 | 已实现能力 |
|---|---|---|
| 用户认证 | `MirrorAgent-java/src/main/java/com/mirror/agent/auth/AuthController.java` | 注册、登录、JWT 身份校验 |
| 能力画像 | `MirrorAgent-java/src/main/java/com/mirror/agent/controller/ProfileController.java` | 当前用户画像摘要查询 |
| 面试历史 | `MirrorAgent-java/src/main/java/com/mirror/agent/controller/HistoryController.java` | 历史列表、会话详情、题目复盘 |
| 复习计划 | `MirrorAgent-java/src/main/java/com/mirror/agent/controller/ReviewController.java` | 今日复习、复习项查询、导入和评分 |
| 模型用量 | `MirrorAgent-java/src/main/java/com/mirror/agent/controller/UsageController.java` | Token、耗时与预估费用汇总 |
| 商业化 | `MirrorAgent-java/src/main/java/com/mirror/agent/controller/BillingController.java` | 套餐、订单、钱包、模拟支付和人工核销 |

## 2. 数据一致性与用户隔离

- `MySQLStore#saveProfile` 使用 `@Transactional` 保存长期画像。
- `MySQLStore#saveInterviewRecord` 使用 `@Transactional` 保存面试记录与报告。
- 画像默认先写 MySQL，再更新 Redis；Redis 写失败时清理陈旧缓存且不阻断主流程。
- Redis 未命中时回源 MySQL 并回填，画像缓存 TTL 为 2 小时。
- 画像、会话和题库查询均按 `userId` 限制数据范围。
- Flyway `V1__baseline_schema.sql` 管理 MySQL 表结构，Hibernate 仅校验实体，不再执行 `ddl-auto=update`。

## 3. 生产安全与并发

- `JwtAuthenticationFilter` 统一解析 Bearer Token，除注册、登录、健康检查和 WebSocket 握手外，REST 接口默认要求认证。
- WebSocket 连接建立后通过 `auth` 消息提交 JWT，不再把 Token 放入 URL；认证超时或失败会以 `1008` 关闭连接。
- CORS 和 WebSocket Origin 改为环境变量白名单。
- 面试与题库解析使用有界线程池，队列满时快速返回“请求较多”，避免无界线程导致 OOM。
- 上传扩展名、上传大小、WebSocket 文本消息大小和空闲时间均可配置。
- ChatModel Observation 记录每次调用的真实 Token、耗时、模型和可配置费用，面试图节点与异步任务均绑定用户上下文。
- Redis 原子计数限制单账号每日面试场次，`DAILY_INTERVIEW_LIMIT=0` 时关闭限制。

## 4. Agent 编排与检索

- `StateGraph` 编排 JD 分析、简历匹配、出题、面试、评估和复习流程。
- 基础题出题时，[Orchestrator](../MirrorAgent-java/src/main/java/com/mirror/agent/graph/Orchestrator.java) 依次调用 Milvus 和 BM25，按文档 ID 去重后交给 [Reranker](../MirrorAgent-java/src/main/java/com/mirror/agent/rag/Reranker.java) 排序，取首条候选题。当前流程未调用 RRF 融合器。
- WebSocket 每路使用独立阻塞队列，通过有界专用线程池隔离多会话任务。
- 模型异常或低置信度场景具有模板降级与人工复盘路径。

## 5. 测试与 CI

- CI：`.github/workflows/ci.yml`
- 后端测试：`cd MirrorAgent-java && mvn -B -ntp test`
- 前端 Vitest：4/4 通过。
- 前端检查：`cd MirrorAgent-web && npm ci && npm test && npm run lint && npm run build`
- 基础设施配置：`docker compose -f MirrorAgent-java/docker-compose.yml config --quiet`
- Docker 镜像：CI 会分别构建后端和前端镜像，验证多阶段 Dockerfile。
- 完整启动：`docker compose --profile app up -d --build --wait` 会启动基础设施、后端和 Nginx 前端。
- 健康检查：`/health` 提供存活探针，`/actuator/health` 汇总数据库与 Redis 状态。
- 离线检索报告：`MirrorAgent-java/data/eval/reports/`。

## 6. 数据边界

- RAG 指标来自小规模人工标注集，属于离线评测，不代表线上效果。
- MRR 受候选集和样本规模影响，不作为主要效果指标。
- 当前未覆盖生产流量、多实例并发、长时间稳定性及真实模型成本。
