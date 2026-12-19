<div align="center">
  <img src="docs/assets/mirror-agent-icon.svg" width="88" alt="MirrorAgent" />
  <h1>MirrorAgent</h1>
  <p><strong>用目标岗位和自己的项目经历，练一场技术面试。</strong></p>
  <p>对照 JD 找出简历缺口，逐题练习和追问，再按薄弱点安排复习。</p>
  <p>
    <a href="#快速开始">快速开始</a> ·
    <a href="#试一场面试">试一场面试</a> ·
    <a href="#系统架构">系统架构</a> ·
    <a href="docs/ARCHITECTURE.md">实现细节</a> ·
    <a href="docs/DEPLOYMENT.md">部署指南</a>
  </p>
</div>

## 面试流程

假设你在简历里写了「用 Redis 缓存商品详情」。面试官可能先问缓存击穿的成因，再追问你在项目里如何处理热点商品过期，最后请你设计大促期间的降级方案。MirrorAgent 把这三类问题分阶段安排，逐题给出得分、答到的要点和遗漏项。

![面试流程：岗位分析、简历匹配、出题规划、逐题面试、低分巩固、综合评估和复习规划](docs/assets/interview-flow.svg)

- **题目从哪里来？** 基础题优先查个人题库，没找到候选题时由模型补题。项目经历和系统设计题由模型结合岗位分析与简历匹配结果生成。题目下方会标明来源。
- **下一题怎么选？** 每个阶段从中等难度开始，连续两道主问题都达到 70 分就提高目标难度，连续两道都低于 70 分就降低难度。三个阶段最多问 8、5、2 道主问题，追问另计。
- **上次答错的还会再问吗？** 系统从近期薄弱点中筛选与新岗位相关的技能，提供给出题规划器。换一个岗位，参与规划的薄弱点也会变。

## 快速开始

准备好 Docker Compose 和 DashScope API Key。完整容器模式会构建前后端镜像，并启动 MySQL、Redis、Milvus、etcd 和 MinIO。

### 1. 配置本地环境

从仓库根目录进入后端目录。首次运行时复制 [环境变量模板](MirrorAgent-java/.env.example)，已有 `.env` 时保留原文件。

```sh
cd MirrorAgent-java
cp .env.example .env
```

在 `MirrorAgent-java/.env` 中填入自己的 `DASHSCOPE_API_KEY`，并将 `JWT_SECRET` 换成至少 32 字节的随机密钥，可用 `openssl rand -hex 32` 生成。请勿提交真实凭据。

### 2. 启动服务

在同一目录执行以下命令。

```sh
docker compose --profile app up -d --build --wait
```

打开 [本地工作台](http://localhost:5173) 注册并登录。后端的 [存活检查](http://localhost:9090/health) 应返回 `ok`，[健康检查](http://localhost:9090/actuator/health) 包含数据库和 Redis 状态。

查看启动日志用 `docker compose --profile app logs -f backend frontend`。停止服务用 `docker compose --profile app down`。

<details>
<summary>开发模式 · 用本机 JDK 21、Maven 3.9+ 和 Node.js 20.19.0 分别启动前后端</summary>

完成第 1 步后，跳过完整容器启动命令。在第一个终端的 `MirrorAgent-java` 目录运行以下命令。

```sh
docker compose up -d --wait
mvn spring-boot:run
```

在第二个终端从仓库根目录启动前端。

```sh
cd MirrorAgent-web
npm ci
npm run dev
```

[Vite](MirrorAgent-web/vite.config.ts) 会将 `/api` 和 `/ws` 代理到本机 9090 端口。访问 `http://localhost:5173` 即可。

</details>

## 试一场面试

进入 **模拟面试 → 开始面试**，把下面两段示例分别粘贴到 JD 和简历输入框。体验流程无需上传题库，调用模型可能产生费用，建议先用脱敏材料。

| 输入 | 可直接粘贴的示例 |
| --- | --- |
| 岗位描述 | Java 后端工程师，负责电商商品服务。熟悉 Spring Boot、MySQL 和 Redis，能分析缓存一致性问题，有高并发系统设计经验。 |
| 简历 | 我负责商品详情接口，用 Redis 缓存热门商品，更新商品时先写 MySQL 再删除缓存。大促压测时遇到热点商品同时失效，后来加入了互斥锁和随机过期时间。 |

1. 选 **开始面试**，回答第一题，查看分数和反馈。如有追问，可以补充刚才遗漏的细节。
2. 如果只想验证流程，等第一道主问题完成后点 **终止面试**，系统会根据已有作答生成报告。首题作答前终止则没有报告。
3. 在 **历史会话** 回看报告和复习计划，在 **学习统计** 查看薄弱点变化，在 **今日复习** 给到期的知识点打分，系统据此安排下一次复习。

只想检查简历时，填写材料后选 **仅生成匹配报告**。这一步不会启动面试，之后正式面试需重新填写材料。

想练自己的题，可以在开始前点 **上传题库**，选择 PDF、DOCX、TXT 或 Markdown，等待导入成功。仓库提供了 [Redis 示例](MirrorAgent-java/data/questions/redis_interview/redis_interview.md) 和 [其他主题题库](MirrorAgent-java/data/questions)。也可以直接在对话框练习快速测验、概念精讲、项目亮点提炼和技术对比。

## 系统架构

浏览器通过 REST 查询历史记录、画像和复习任务，通过 WebSocket 提交材料和答案、接收问题与评分。Spring Boot 在同一进程内运行面试编排和题库检索，每场面试有独立的答题队列。

![系统架构：React 通过 REST 与 WebSocket 连接 Spring Boot，后端使用 MySQL、Redis、Milvus 和 DashScope](docs/assets/system-architecture.svg)

| 想了解什么 | 从这里读代码 |
| --- | --- |
| 前端如何发起面试、展示反馈 | [ChatWindow.tsx](MirrorAgent-web/src/components/ChatWindow.tsx) · [WebSocket 客户端](MirrorAgent-web/src/api/ws.ts) |
| WebSocket 消息如何进入面试图 | [WebSocketHandler](MirrorAgent-java/src/main/java/com/mirror/agent/handler/WebSocketHandler.java) · [Orchestrator](MirrorAgent-java/src/main/java/com/mirror/agent/graph/Orchestrator.java) |
| 题库如何召回，难度如何变化 | [检索与重排](MirrorAgent-java/src/main/java/com/mirror/agent/rag) · [StageScheduler](MirrorAgent-java/src/main/java/com/mirror/agent/graph/StageScheduler.java) |
| 薄弱点和复习日期如何更新 | [LongTermMemory](MirrorAgent-java/src/main/java/com/mirror/agent/memory/LongTermMemory.java) · [Sm2Scheduler](MirrorAgent-java/src/main/java/com/mirror/agent/review/Sm2Scheduler.java) |

[架构详解](docs/ARCHITECTURE.md) 进一步说明消息时序、出题分支、得分阈值和存储边界。

## 配置与部署

| 常用配置 | 应用默认值 | 作用 |
| --- | --- | --- |
| `LLM_MODEL` | `qwen-plus` | 岗位分析、出题、评分和报告生成 |
| `EMBEDDING_MODEL` | `text-embedding-v3` | 题目与查询向量化 |
| `RERANKER_TYPE` | `cross-encoder` | 候选题重排，也支持 `llm` 和 `none` |
| `RERANK_MODEL` | `gte-rerank-v2` | 专用重排模型 |
| `DAILY_INTERVIEW_LIMIT` | `5` | 每账号每日免费场次，`0` 表示不限 |
| `LLM_INPUT_PRICE_PER_MILLION` / `LLM_OUTPUT_PRICE_PER_MILLION` | `0` | 每百万输入、输出 Token 单价。未配置时预估费用为零 |

[应用配置](MirrorAgent-java/src/main/resources/application.yml) 列出了上传限制、来源白名单、并发、额度和计费选项。容器模式下，检查 [Compose 中 backend 的 environment](MirrorAgent-java/docker-compose.yml) 是否传入了要调整的变量。

本地 Compose 会暴露基础设施端口。公网部署请使用 [生产配置](MirrorAgent-java/docker-compose.prod.yml) 和 [部署指南](docs/DEPLOYMENT.md)，替换示例凭据，限制允许访问的来源，并保持模拟支付关闭。

## 开发验证

从仓库根目录执行。前端需先在 `MirrorAgent-web` 目录完成 `npm ci`。

```sh
cd MirrorAgent-java
mvn test
cd ../MirrorAgent-web
npm test
npm run lint
npm run build
```

[CI 工作流](.github/workflows/ci.yml) 还会校验 Compose 配置并构建前后端镜像。[离线检索评测](docs/benchmarks/rag-eval.md) 记录了 50 条样本的实验配置和召回指标，适合用来比较检索策略。

<details>
<summary>在本地重跑 RAG 评测</summary>

在 `MirrorAgent-java` 目录运行，需先配置模型并启动基础设施。准备步骤会清空 `eval_user` 的旧向量数据并重建索引。下面的命令将新清单、样本和报告写到 `target` 下，保留仓库自带的评测文件。

```sh
mvn spring-boot:run "-Dspring-boot.run.arguments=eval --prepare --manifest target/eval/manifest.json"
mvn spring-boot:run "-Dspring-boot.run.arguments=eval --gen-dataset --manifest target/eval/manifest.json --dataset target/eval/dataset.json"
mvn spring-boot:run "-Dspring-boot.run.arguments=eval --execute --manifest target/eval/manifest.json --dataset target/eval/dataset.json --out target/eval/reports"
```

</details>
