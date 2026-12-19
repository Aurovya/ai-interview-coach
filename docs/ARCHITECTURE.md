# MirrorAgent 系统架构

[返回项目首页](../README.md) · [面试编排](#面试编排) · [题目来源](#题目来源) · [评分与复习](#评分与复习) · [部署指南](DEPLOYMENT.md)

MirrorAgent 的运行单元是一个 React 客户端和一个 Spring Boot 应用。面试编排、对话技能、内存检索和业务接口都在同一个 Java 进程中。下面沿着一次 `start_interview` 请求，说明题目如何产生、答题如何驱动下一轮，以及哪些数据能留到下一场。

![客户端、Spring Boot 内部模块及其外部依赖](assets/system-architecture.svg)

## 请求入口

| 用户操作 | 通道 | 后端处理 |
| --- | --- | --- |
| 注册、登录 | `POST /api/register`、`POST /api/login` | [AuthController](../MirrorAgent-java/src/main/java/com/mirror/agent/auth/AuthController.java) 签发 JWT，后续受保护的 REST 请求使用 Bearer Token |
| 上传题库 | `/ws` · `upload_questions` | 解析文件、提取题目、写入索引，返回 `upload_result` |
| 仅生成匹配报告 | `/ws` · `match_check` | 直接调用 JD 分析和简历匹配，返回 `match_report`，不启动面试图 |
| 模拟面试 | `/ws` · `start_interview`、`answer`、`quit_interview` | 检查额度，启动面试任务，通过当前连接收发问题和答案 |
| 自由对话 | `/ws` · `chat` | 处理当前技能或匹配新技能，未命中时由 `ChatAgent` 流式回复 |
| 查看历史、画像和复习项 | `GET /api/history`、`/api/profile/summary`、`/api/review/today` | [业务控制器](../MirrorAgent-java/src/main/java/com/mirror/agent/controller) 按登录用户读取数据 |

默认开启认证。[WSClient](../MirrorAgent-web/src/api/ws.ts) 建立连接后在 `auth` 消息中提交 JWT。[WebSocketHandler](../MirrorAgent-java/src/main/java/com/mirror/agent/handler/WebSocketHandler.java) 校验成功后将用户名绑定到当前连接，并返回 `connected`。前端由 [chatStore](../MirrorAgent-web/src/store/chatStore.ts) 把服务器事件转换为对话消息、得分卡片和报告。

### 一个回答如何回到正在运行的面试

1. 收到 `start_interview` 后，处理器检查 JD、简历和账号额度，为本场创建 `LinkedBlockingQueue`，把面试任务交给线程池。线程池也处理题库导入和匹配自检，默认最多并发 16 个任务、排队 100 个。
2. 面试节点通过 [InterviewCallbacks](../MirrorAgent-java/src/main/java/com/mirror/agent/graph/InterviewCallbacks.java) 发出 `question`，再调用 `getUserAnswer()` 等待当前队列的下一条消息。WebSocket 消息处理器仍可接收 `answer` 并把答案放入队列。
3. 节点收到答案后触发评分，通过 `score` 推送分数、反馈、命中点和遗漏点。需要追问时复用当前题号，再等一次答案。
4. 主动终止和连接断开都会向队列投递退出信号。任务结束时处理器在 `finally` 中尝试发送 `interview_complete`。该事件只表示任务结束，前端分别通过 `report` 和 `review_plan` 接收结果。

## 面试编排

[Orchestrator.runInterview](../MirrorAgent-java/src/main/java/com/mirror/agent/graph/Orchestrator.java) 为每场面试创建独立的 `Ctx` 和 Spring AI Alibaba `StateGraph`。图负责节点顺序和退出分支，`Ctx` 保存岗位分析、匹配结果、候选题、问答历史和报告。重复提问发生在 `interview` 节点内部。

![七个图节点、三阶段主问题上限、逐题循环及提前退出分支](assets/interview-flow.svg)

| 节点 | 执行者 | 交给下一步的结果 |
| --- | --- | --- |
| `jd_analysis` | `JDAnalyzer` | 岗位、经验级别、必备技能、加分技能和重点主题 |
| `resume_match` | `ResumeMatcher` | 简历匹配度、技能差距与项目线索 |
| `question_plan` | `QuestionPlanner` 和检索模块 | 按题型、技能、难度标记的候选题 |
| `interview` | `StageScheduler` 和 `Interviewer` | 主问题、原始回答、可选的追问回答、得分和反馈 |
| `weak_review` | `Orchestrator` | 对低于 60 分且有参考答案的题目推送巩固内容，无需再作答 |
| `evaluation` | `Evaluator` | 根据已完成的问答生成整场评估报告 |
| `review_plan` | `ReviewPlanner` 和存储模块 | 推送复习计划，保存面试记录与画像快照 |

**退出分支**由 `afterInterview` 判断。用户终止且问答历史为空时直接结束。已有作答时仍会执行最后三个节点。若在等待追问答案时退出，已完成的主问题会保留在问答历史中。

## 题目来源

### 个人题库如何建立

上传 PDF、DOCX、TXT 或 Markdown 后，后端按用户和文件名查询 Redis 中的内容摘要。摘要相同则跳过导入，否则由 [DocumentLoader](../MirrorAgent-java/src/main/java/com/mirror/agent/loader/DocumentLoader.java) 提取文本，[QuestionParser](../MirrorAgent-java/src/main/java/com/mirror/agent/loader/QuestionParser.java) 调用模型解析题目、参考答案、难度与技能标签。

- [MilvusStore](../MirrorAgent-java/src/main/java/com/mirror/agent/rag/MilvusStore.java) 将题目写入共享集合 `mirror_questions`，检索时用 `user_id` 过滤。同名更新先移除该用户在该文件下的旧向量。
- [BM25Manager](../MirrorAgent-java/src/main/java/com/mirror/agent/rag/BM25Manager.java) 按用户维护进程内索引，上传时追加题目和参考答案。索引随进程结束而丢失。Milvus 使用的 etcd 和 MinIO 由 Compose 一并启动。

### 一个方向如何变成一道候选题

先取最近 30 天内得分最低的至多 10 个薄弱点，再用 JD 必备技能、加分技能和重点主题筛选。匹配时忽略大小写，检查主题与技能名是否互相包含。`QuestionPlanner.planDirections` 结合筛选结果、岗位分析和简历匹配结果规划出题方向。

| 出题方向 | 选题路径 |
| --- | --- |
| 基础知识 `basic` | 优先以 `searchQuery` 检索，缺失时用主题名。Milvus 和 BM25 各取最多 10 条，按文档 ID 去重，重排后取首条 |
| 基础知识未召回候选 | 将该方向交给 `assembleQuestions` 生成题目 |
| 项目经历 `experience`、系统设计 `design` | 直接交给 `assembleQuestions`，跳过个人题库检索 |

[Reranker](../MirrorAgent-java/src/main/java/com/mirror/agent/rag/Reranker.java) 默认使用 `cross-encoder`，也能选择 `llm` 或 `none`。默认策略调用失败时保留原候选顺序。仓库中的 `RRFusion` 没有接入这条出题路径。[离线评测](benchmarks/rag-eval.md) 使用独立的评测配置，不能将报告中的 TopK 直接当成面试取题数。

## 评分与复习

[StageScheduler](../MirrorAgent-java/src/main/java/com/mirror/agent/graph/StageScheduler.java) 依次从基础知识、项目经历、系统设计中最多抽取 8、5、2 道主问题。空阶段跳过，切换阶段时回到中等难度并清零连续计数。[QuestionPool](../MirrorAgent-java/src/main/java/com/mirror/agent/graph/QuestionPool.java) 优先取目标难度的题，取不到时按相邻难度回退。

同一份主问题得分会影响几个不同的决定。追问会单独评分并推送，调节难度和更新薄弱点使用主问题得分。

| 决定 | 规则 |
| --- | --- |
| 是否追问 | 得分在 `[30, 80)`，评分结果建议追问且存在遗漏要点时，最多追问一次 |
| 下一题难度 | 连续至少两题得分 ≥ 70 时上调一档，连续至少两题 < 70 时下调一档，受难度上下限约束 |
| 是否列为薄弱点 | 按技能更新，< 60 时新增或更新，≥ 80 时移除已有薄弱点 |
| 是否加入今日复习 | < 80 且该技能还没有复习项时创建到期任务，≥ 80 时将已有复习项标为已掌握 |

例如，某项技能首次得到 **65 分**，会创建复习项，但不会新增长期薄弱点，也不会在本场结束时展示低分巩固内容。

**复习计划**依据本场报告生成，[ReviewPlanner](../MirrorAgent-java/src/main/java/com/mirror/agent/agent/ReviewPlanner.java) 可按需搜索 GitHub 项目。**今日复习**按技能维护到期日期，用户通过 `POST /api/review/grade` 提交自评后，[Sm2Scheduler](../MirrorAgent-java/src/main/java/com/mirror/agent/review/Sm2Scheduler.java) 用 SM-2 算法计算下次复习时间。

## 数据与运行边界

- **本场状态**保存在 Java 进程中，包括答题队列和问答上下文。断线后重新建立 WebSocket 连接不会恢复原来的答题队列。
- **跨场画像**由 [CombinedStore](../MirrorAgent-java/src/main/java/com/mirror/agent/memory/CombinedStore.java) 先写 MySQL 再写 Redis。缓存写失败时尝试删除旧键。读取时先查 Redis，未命中则读 MySQL 并回填，缓存有效期为 2 小时。
- **历史数据**由 [MySQLStore](../MirrorAgent-java/src/main/java/com/mirror/agent/memory/MySQLStore.java) 保存报告、复习计划、画像快照和复习项。数据库结构由 [Flyway 迁移](../MirrorAgent-java/src/main/resources/db/migration) 管理，Hibernate 启动时校验表结构。
- **面试额度**由 [InterviewAccessService](../MirrorAgent-java/src/main/java/com/mirror/agent/billing/InterviewAccessService.java) 优先使用 Redis 记录的每日免费次数，用完后再扣钱包次数。任务入队失败时释放对应额度。订单支持人工核销和开发环境模拟支付。
- **模型用量**由 [ChatUsageObservationHandler](../MirrorAgent-java/src/main/java/com/mirror/agent/usage/ChatUsageObservationHandler.java) 记录对话模型的 Token、耗时与预估费用。`GET /api/usage/summary?days=30` 查询当前账号的汇总结果。
