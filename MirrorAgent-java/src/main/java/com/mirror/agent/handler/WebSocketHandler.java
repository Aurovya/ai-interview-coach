package com.mirror.agent.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.mirror.agent.agent.*;
import com.mirror.agent.auth.JwtService;
import com.mirror.agent.config.AppConfig;
import com.mirror.agent.graph.*;
import com.mirror.agent.loader.*;
import com.mirror.agent.memory.*;
import com.mirror.agent.model.*;
import com.mirror.agent.rag.*;
import com.mirror.agent.skill.*;
import com.mirror.agent.billing.InterviewAccess;
import com.mirror.agent.usage.UsageContext;
import com.mirror.agent.billing.InterviewAccessService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/**
 * WebSocket 处理器（与 Go 版本 ws_handler.go 完全一致的协议和逻辑）
 * - handleChat：3 级优先级（active skill → skill match → ChatAgent）
 * - handleStartInterview：创建 Orchestrator，异步运行面试
 * - handleAnswer：通过 answerCh 传递用户回答
 * - handleUploadQuestions：base64 解码 → SHA256 去重 → LLM 解析 → Milvus + BM25
 * - handleQuitInterview：用户主动终止
 */
@Slf4j
@Component
public class WebSocketHandler extends TextWebSocketHandler {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private final Orchestrator orchestrator;
    private final ChatAgent chatAgent;
    private final IntentRouter intentRouter;
    private final SkillRegistry skillRegistry;
    private final DocumentLoader documentLoader;
    private final QuestionParser questionParser;
    private final WebLoader webLoader;
    private final MilvusStore milvusStore;
    private final BM25Manager bm25Manager;
    private final RedisStore redisStore;
    private final JwtService jwtService;
    private final ChatModel chatModel;
    private final JDAnalyzer jdAnalyzer;
    private final ResumeMatcher resumeMatcher;
    private final InterviewAccessService interviewAccessService;
    private final boolean authEnabled;
    private final long webSocketAuthTimeoutMs;
    private final long maxUploadBytes;
    private static final String DISCONNECTED_ANSWER = "__WS_DISCONNECTED__";

    /** session 管理 */
    private final Map<String, WSSession> sessions = new ConcurrentHashMap<>();

    /**
     * 面试 / 题库上传使用独立的有界线程池，避免公网高并发时无限创建线程导致 OOM。
     */
    private final ExecutorService asyncExecutor;
    private final ScheduledExecutorService authTimeoutExecutor;

    public WebSocketHandler(Orchestrator orchestrator, ChatAgent chatAgent,
                            IntentRouter intentRouter, SkillRegistry skillRegistry,
                            DocumentLoader documentLoader, QuestionParser questionParser,
                            WebLoader webLoader, MilvusStore milvusStore,
                            BM25Manager bm25Manager, RedisStore redisStore,
                            JwtService jwtService, ChatModel chatModel,
                            JDAnalyzer jdAnalyzer, ResumeMatcher resumeMatcher,
                            InterviewAccessService interviewAccessService, AppConfig appConfig) {
        this.orchestrator = orchestrator;
        this.chatAgent = chatAgent;
        this.intentRouter = intentRouter;
        this.skillRegistry = skillRegistry;
        this.documentLoader = documentLoader;
        this.questionParser = questionParser;
        this.webLoader = webLoader;
        this.milvusStore = milvusStore;
        this.bm25Manager = bm25Manager;
        this.redisStore = redisStore;
        this.jwtService = jwtService;
        this.chatModel = chatModel;
        this.jdAnalyzer = jdAnalyzer;
        this.resumeMatcher = resumeMatcher;
        this.interviewAccessService = interviewAccessService;
        this.authEnabled = appConfig.getAuth().isEnabled();
        this.webSocketAuthTimeoutMs = appConfig.getSecurity().getWebSocketAuthTimeoutMs();
        this.maxUploadBytes = appConfig.getSecurity().getMaxUploadBytes();

        int maxConcurrentTasks = Math.max(1, appConfig.getSecurity().getMaxConcurrentTasks());
        int queueCapacity = Math.max(1, appConfig.getSecurity().getTaskQueueCapacity());
        ThreadFactory workerFactory = runnable -> {
            Thread thread = new Thread(runnable, "interview-async-worker");
            thread.setDaemon(true);
            return thread;
        };
        this.asyncExecutor = new ThreadPoolExecutor(
                maxConcurrentTasks,
                maxConcurrentTasks,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                workerFactory,
                new ThreadPoolExecutor.AbortPolicy()
        );
        this.authTimeoutExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ws-auth-timeout");
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    public void shutdown() {
        authTimeoutExecutor.shutdownNow();
        asyncExecutor.shutdownNow();
    }

    /** WebSocket 会话状态 */
    private static class WSSession {
        WebSocketSession conn;
        String userID;
        List<org.springframework.ai.chat.messages.Message> chatHistory = new ArrayList<>();
        Skill activeSkill;
        SkillState skillState;
        BlockingQueue<String> answerCh = new LinkedBlockingQueue<>();
        volatile boolean interviewRunning = false;
        volatile boolean authenticated = false;
        ScheduledFuture<?> authTimeout;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        WSSession ws = new WSSession();
        ws.conn = session;
        ws.authenticated = !authEnabled;
        ws.userID = authEnabled ? null : "anonymous";
        sessions.put(session.getId(), ws);

        if (authEnabled) {
            if (webSocketAuthTimeoutMs > 0) {
                ws.authTimeout = authTimeoutExecutor.schedule(() -> {
                    sendServerMsg(session, ServerMsg.builder()
                            .type("error")
                            .message("连接认证超时，请重新登录")
                            .build());
                    closeSession(session, CloseStatus.POLICY_VIOLATION, "认证超时");
                }, webSocketAuthTimeoutMs, TimeUnit.MILLISECONDS);
            }
            log.info("[WS] 连接建立，等待认证 (sessionId={})", session.getId());
        } else {
            log.info("[WS] 匿名连接建立 (sessionId={})", session.getId());
            sendServerMsg(session, ServerMsg.builder().type("connected").content("连接成功").build());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        WSSession removed = sessions.remove(session.getId());
        if (removed != null) {
            if (removed.authTimeout != null) {
                removed.authTimeout.cancel(false);
            }
            if (removed.interviewRunning) {
                removed.answerCh.offer(DISCONNECTED_ANSWER);
            }
        }
        log.info("[WS] 连接关闭 (sessionId={})", session.getId());
    }
    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        WSSession ws = sessions.get(session.getId());
        if (ws == null) return;

        try {
            ClientMsg msg = objectMapper.readValue(message.getPayload(), ClientMsg.class);
            String type = msg.getType() != null ? msg.getType() : "";

            if ("auth".equals(type)) {
                handleAuth(ws, msg);
                return;
            }

            if (!ws.authenticated) {
                sendServerMsg(ws.conn, ServerMsg.builder()
                        .type("error")
                        .message("请先完成登录认证")
                        .build());
                return;
            }

            switch (type) {
                case "chat" -> handleChat(ws, msg);
                case "start_interview" -> handleStartInterview(ws, msg);
                case "match_check" -> handleMatchCheck(ws, msg);
                case "answer" -> handleAnswer(ws, msg);
                case "upload_questions" -> handleUploadQuestions(ws, msg);
                case "quit_interview" -> handleQuitInterview(ws, msg);
                default -> sendServerMsg(ws.conn, ServerMsg.builder()
                        .type("error")
                        .message("未知消息类型: " + msg.getType())
                        .build());
            }
        } catch (Exception e) {
            log.error("[WS] 处理消息异常: {}", e.getMessage(), e);
            sendServerMsg(session, ServerMsg.builder().type("error").message("处理消息失败，请稍后重试").build());
        } finally {
            UsageContext.clear();
        }
    }

    private boolean enqueueTask(WSSession ws, Runnable task) {
        try {
            asyncExecutor.execute(() -> UsageContext.runAs(ws.userID, task));
            return true;
        } catch (RejectedExecutionException e) {
            ws.interviewRunning = false;
            sendServerMsg(ws.conn, ServerMsg.builder()
                    .type("error")
                    .message("当前请求较多，请稍后重试")
                    .build());
            return false;
        }
    }
    private void handleAuth(WSSession ws, ClientMsg msg) {
        if (!authEnabled) {
            ws.authenticated = true;
            ws.userID = "anonymous";
            sendServerMsg(ws.conn, ServerMsg.builder().type("connected").content("连接成功").build());
            return;
        }
        if (ws.authenticated) {
            sendServerMsg(ws.conn, ServerMsg.builder().type("connected").content("认证成功").build());
            return;
        }

        String token = msg.getContent() == null ? "" : msg.getContent().trim();
        if (token.isEmpty() || token.length() > 4096) {
            sendServerMsg(ws.conn, ServerMsg.builder()
                    .type("error")
                    .message("登录状态无效，请重新登录")
                    .build());
            closeSession(ws.conn, CloseStatus.POLICY_VIOLATION, "认证失败");
            return;
        }

        try {
            String username = jwtService.validateToken(token);
            ws.userID = username;
            ws.authenticated = true;
            if (ws.authTimeout != null) {
                ws.authTimeout.cancel(false);
                ws.authTimeout = null;
            }
            log.info("[WS] 用户 {} 认证成功 (sessionId={})", username, ws.conn.getId());
            sendServerMsg(ws.conn, ServerMsg.builder()
                    .type("connected")
                    .content("认证成功")
                    .build());
        } catch (Exception e) {
            log.warn("[WS] token 验证失败: {}", e.getMessage());
            sendServerMsg(ws.conn, ServerMsg.builder()
                    .type("error")
                    .message("登录已过期，请重新登录")
                    .build());
            closeSession(ws.conn, CloseStatus.POLICY_VIOLATION, "认证失败");
        }
    }

    private void closeSession(WebSocketSession session, CloseStatus status, String reason) {
        try {
            if (session.isOpen()) {
                session.close(status.withReason(reason));
            }
        } catch (Exception e) {
            log.debug("[WS] 关闭连接失败: {}", e.getMessage());
        }
    }
    /**
     * 聊天消息处理：3 级优先级
     * 1. 已激活的 Skill 继续处理
     * 2. SkillRegistry 匹配新 Skill
     * 3. ChatAgent 兜底
     */
    private void handleChat(WSSession ws, ClientMsg msg) {
        String rawContent = msg.getContent() != null ? msg.getContent() : "";
        String userIntent = extractUserText(rawContent);
        String input = resolveInput(rawContent);

        // 优先级 1：已激活的 Skill
        if (ws.activeSkill != null) {
            if (SkillUtils.isQuitCommand(userIntent) || (ws.skillState != null && ws.skillState.isExpired())) {
                ws.activeSkill = null;
                ws.skillState = null;
                sendServerMsg(ws.conn, ServerMsg.builder().type("chat_reply").content("已退出技能模式。").build());
                return;
            }

            // 增强（Go 版本无）：技能会话进行中，若用户又发出明确的新技能/新测验意图
            // （例如测验做到一半再说「来几道 mysql 面试题」），则结束当前会话、切换到新技能，
            // 而不是把这句话当成当前题目的回答。普通的答题内容不含触发词，不会被误切。
            if (skillRegistry.match(userIntent) == null) {
                SkillResponse resp = ws.activeSkill.handle(input, ws.skillState);
                ws.skillState = resp.getState();
                if (resp.isDone()) {
                    ws.activeSkill = null;
                    ws.skillState = null;
                }
                sendServerMsg(ws.conn, ServerMsg.builder().type("chat_reply").content(resp.getContent()).build());
                return;
            }
            // 命中新的技能意图：清空当前会话，落到下方「优先级 2」开启新技能
            ws.activeSkill = null;
            ws.skillState = null;
        }

        // 优先级 2：匹配新 Skill
        Skill matched = skillRegistry.match(userIntent);
        if (matched != null) {
            ws.activeSkill = matched;
            ws.skillState = SkillState.create(matched.name());
            ws.skillState.setUserId(ws.userID);

            SkillResponse resp = matched.handle(input, ws.skillState);
            ws.skillState = resp.getState();
            if (resp.isDone()) {
                ws.activeSkill = null;
                ws.skillState = null;
            }
            sendServerMsg(ws.conn, ServerMsg.builder().type("chat_reply").content(resp.getContent()).build());
            return;
        }

        // 优先级 3：ChatAgent 流式兜底（逐 token 推送）
        try {
            chatAgent.stream(ws.chatHistory, input, userIntent, token ->
                    sendServerMsg(ws.conn, ServerMsg.builder().type("token").content(token).build()));
        } catch (Exception e) {
            log.warn("[WS] 流式生成异常: {}", e.getMessage());
            sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("生成失败: " + e.getMessage()).build());
        }
        sendServerMsg(ws.conn, ServerMsg.builder().type("stream_end").build());
    }

    /**
     * 开始面试
     */
    private void handleStartInterview(WSSession ws, ClientMsg msg) {
        if (ws.interviewRunning) {
            sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("面试已在进行中").build());
            return;
        }

        String jdText = msg.getJd() != null ? msg.getJd() : "";
        String resumeText = msg.getResume() != null ? msg.getResume() : "";

        if (jdText.isEmpty() || resumeText.isEmpty()) {
            sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("JD 和简历不能为空").build());
            return;
        }

        InterviewAccess access = interviewAccessService.tryAcquire(ws.userID);
        if (!access.allowed()) {
            sendServerMsg(ws.conn, ServerMsg.builder()
                    .type("error")
                    .message(access.message())
                    .build());
            return;
        }

        // 解析 JD / 简历输入：支持 [FILE:] 文件、URL 抓取、纯文本（与 Go resolveInput 一致）
        jdText = resolveInput(jdText);
        resumeText = resolveInput(resumeText);

        ws.interviewRunning = true;
        ws.answerCh = new LinkedBlockingQueue<>();

        String finalJdText = jdText;
        String finalResumeText = resumeText;
        boolean queued = enqueueTask(ws, () -> {
            try {
                InterviewCallbacks callbacks = new InterviewCallbacks() {
                    @Override
                    public void onStageChange(String stage, String message) {
                        sendServerMsg(ws.conn, ServerMsg.builder()
                                .type("stage_change").stage(stage).message(message).build());
                    }

                    @Override
                    public void onQuestion(int questionNum, String content) {
                        sendServerMsg(ws.conn, ServerMsg.builder()
                                .type("question").questionNum(questionNum).content(content).build());
                    }

                    @Override
                    public void onScore(AnswerScore score) {
                        sendServerMsg(ws.conn, ServerMsg.builder()
                                .type("score")
                                .score(score.getScore())
                                .feedback(score.getFeedback())
                                .keyPointsHit(score.getKeyPointsHit())
                                .keyPointsMissed(score.getKeyPointsMissed())
                                .build());
                    }

                    @Override
                    public void onReport(String report) {
                        sendServerMsg(ws.conn, ServerMsg.builder()
                                .type("report").content(report).build());
                    }

                    @Override
                    public void onReviewPlan(String plan) {
                        sendServerMsg(ws.conn, ServerMsg.builder()
                                .type("review_plan").content(plan).build());
                    }

                    @Override
                    public String getUserAnswer() throws InterruptedException, UserQuitException {
                        String answer = ws.answerCh.take();
                        if (DISCONNECTED_ANSWER.equals(answer)) {
                            throw new UserQuitException();
                        }
                        if ("/quit".equals(answer) || "/exit".equals(answer)
                                || "退出".equals(answer) || "结束面试".equals(answer)) {
                            throw new UserQuitException();
                        }
                        return answer;
                    }
                };

                orchestrator.runInterview(finalJdText, finalResumeText, ws.userID, callbacks);
            } catch (Exception e) {
                log.error("[WS] 面试流程异常: {}", e.getMessage(), e);
                sendServerMsg(ws.conn, ServerMsg.builder()
                        .type("error").message("面试流程异常: " + e.getMessage()).build());
            } finally {
                // 与 Go 版本一致：面试流程结束后（无论正常完成、用户终止或异常）都通知前端
                sendServerMsg(ws.conn, ServerMsg.builder().type("interview_complete").build());
                ws.interviewRunning = false;
            }
        });
        if (!queued) {
            interviewAccessService.release(ws.userID, access);
        }
    }

    /**
     * 用户回答
     */
    private void handleAnswer(WSSession ws, ClientMsg msg) {
        if (!ws.interviewRunning) {
            sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("当前没有进行中的面试").build());
            return;
        }
        ws.answerCh.offer(msg.getContent() != null ? msg.getContent() : "");
    }

    /**
     * 上传题库
     */
    private void handleUploadQuestions(WSSession ws, ClientMsg msg) {
        String filename = msg.getFilename() == null ? "" : msg.getFilename().trim();
        String base64Data = msg.getData();

        if (filename.isEmpty() || base64Data == null || base64Data.isEmpty()) {
            sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("文件名和数据不能为空").build());
            return;
        }
        String lowerName = filename.toLowerCase(Locale.ROOT);
        if (filename.length() > 255
                || !(lowerName.endsWith(".pdf") || lowerName.endsWith(".docx")
                || lowerName.endsWith(".txt") || lowerName.endsWith(".md"))) {
            sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("仅支持 PDF、DOCX、TXT、Markdown 文件").build());
            return;
        }
        long maxEncodedChars = ((maxUploadBytes + 2) / 3) * 4;
        if (base64Data.length() > maxEncodedChars) {
            sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("文件大小超过限制").build());
            return;
        }

        enqueueTask(ws, () -> {
            try {
                // SHA256 去重检查
                String hash = sha256(base64Data);
                String existingHash = redisStore.getFileHash(ws.userID, filename);
                if (hash.equals(existingHash)) {
                    sendServerMsg(ws.conn, ServerMsg.builder()
                            .type("upload_result")
                            .content("✅ 该题库之前已成功导入过（文件内容相同），本次自动跳过、无需重复上传，原有题目继续可用。")
                            .build());
                    return;
                }

                sendServerMsg(ws.conn, ServerMsg.builder()
                        .type("stage_change").stage("upload_parsing").message("正在解析文件内容...").build());

                // 解析文件
                String text = documentLoader.parseBase64File(filename, base64Data);

                sendServerMsg(ws.conn, ServerMsg.builder()
                        .type("stage_change").stage("upload_llm").message("正在用 LLM 提取题目...").build());

                // LLM 解析题目
                QuestionParser.ParseResult result = questionParser.parseQuestionBank(text);

                if (result.getQuestions().isEmpty()) {
                    sendServerMsg(ws.conn, ServerMsg.builder()
                            .type("upload_result")
                            .content(String.format("⚠️ 未能从该文件解析出有效题目（共识别 %d 道，均因内容过短等原因未通过校验）。请确认上传的是面试题库内容。", result.getTotal()))
                            .build());
                    return;
                }

                sendServerMsg(ws.conn, ServerMsg.builder()
                        .type("stage_change").stage("upload_indexing")
                        .message(String.format("正在写入知识库（%d 道题目）...", result.getQuestions().size()))
                        .build());

                // 先删除旧文件的题目
                milvusStore.deleteBySourceFile(ws.userID, filename);

                // 写入 Milvus
                List<MilvusStore.ParsedQuestionInput> milvusQuestions = result.getQuestions().stream()
                        .map(q -> MilvusStore.ParsedQuestionInput.builder()
                                .id(q.getId())
                                .content(q.getContent())
                                .reference(q.getReference())
                                .type(q.getType())
                                .difficulty(q.getDifficulty())
                                .skills(q.getSkills())
                                .build())
                        .toList();
                milvusStore.loadParsedQuestions(ws.userID, filename, milvusQuestions);

                // 写入 BM25
                List<RagDocument> bm25Docs = result.getQuestions().stream()
                        .map(q -> RagDocument.builder()
                                .id(q.getId())
                                .content(q.getContent() + "\n参考答案：" + q.getReference())
                                .build())
                        .toList();
                bm25Manager.appendDocuments(ws.userID, bm25Docs);

                // 保存文件 hash
                redisStore.saveFileHash(ws.userID, filename, hash);

                String resultMsg = String.format("✅ 题库导入成功！成功录入 %d 道题。", result.getSuccess());
                if (result.getFailed() > 0) {
                    resultMsg += String.format("\n（另有 %d 道因题目内容过短等原因被自动忽略，不影响其余题目的正常使用）", result.getFailed());
                }

                sendServerMsg(ws.conn, ServerMsg.builder()
                        .type("upload_result").content(resultMsg)
                        .message(formatParseErrors(result.getErrors())).build());
            } catch (Exception e) {
                log.error("[WS] 题库上传失败: {}", e.getMessage(), e);
                sendServerMsg(ws.conn, ServerMsg.builder()
                        .type("error").message("题库上传失败: " + e.getMessage()).build());
            }
        });
    }

    /**
     * 用户主动终止面试
     */
    private void handleQuitInterview(WSSession ws, ClientMsg msg) {
        if (ws.interviewRunning) {
            ws.answerCh.offer("/quit");
        } else {
            sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("当前没有进行中的面试").build());
        }
    }

    /** 提取用户自己的输入文本：忽略 [FILE:] 文件块，只取 \n---\n 之后的文字（无文件时返回原文） */
    private String extractUserText(String content) {
        if (content == null) return "";
        int sep = content.indexOf("\n---\n");
        if (sep >= 0) return content.substring(sep + 5).trim();
        if (content.startsWith("[FILE:")) return "";
        return content.trim();
    }
    /**
     * 解析输入：处理文件上传、URL 和纯文本
     */
    private String resolveInput(String content) {
        if (content == null) content = "";

        // 处理 [FILE:filename]base64data 格式：一条消息可含多个连续文件块，
        // 末尾用 "\n---\n" 分隔用户补充文本（base64 为单行且不含 [ 与 ---）
        int sep = content.indexOf("\n---\n");
        String fileBlocks = sep >= 0 ? content.substring(0, sep) : content;
        String userText = sep >= 0 ? content.substring(sep + 5).trim() : "";

        if (fileBlocks.startsWith("[FILE:")) {
            StringBuilder resolved = new StringBuilder();
            String rest = fileBlocks;
            boolean hasFile = false;
            while (rest.startsWith("[FILE:")) {
                int endBracket = rest.indexOf(']');
                if (endBracket <= 6) break;
                String filename = rest.substring(6, endBracket);
                rest = rest.substring(endBracket + 1);
                int nextFile = rest.indexOf("[FILE:");
                String base64Data = nextFile >= 0 ? rest.substring(0, nextFile) : rest;
                rest = nextFile >= 0 ? rest.substring(nextFile) : "";
                try {
                    String text = documentLoader.parseBase64File(filename, base64Data.trim());
                    resolved.append("【文件 ").append(filename).append("】\n").append(text).append("\n\n");
                    hasFile = true;
                } catch (Exception e) {
                    log.warn("[WS] 文件解析失败: {}", e.getMessage());
                }
            }
            if (hasFile) {
                if (!userText.isEmpty()) resolved.append("【用户补充】\n").append(userText);
                return resolved.toString().trim();
            }
        } else if (!userText.isEmpty()) {
            content = fileBlocks + "\n" + userText;
        }

        // URL 检测
        if (DocumentLoader.isURL(content)) {
            try {
                return webLoader.extractJDFromURL(content);
            } catch (Exception e) {
                log.warn("[WS] URL 抓取失败: {}", e.getMessage());
                return content;
            }
        }

        return content;
    }


    /** 投递自检：JD × 简历 匹配报告（不进入面试） */
    private void handleMatchCheck(WSSession ws, ClientMsg msg) {
        String jdText = msg.getJd() != null ? msg.getJd() : "";
        String resumeText = msg.getResume() != null ? msg.getResume() : "";
        if (jdText.isEmpty() || resumeText.isEmpty()) {
            sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("请同时提供意向 JD 与简历后再生成匹配报告").build());
            return;
        }
        enqueueTask(ws, () -> {
            try {
                sendServerMsg(ws.conn, ServerMsg.builder().type("stage_change")
                        .stage("match_check").message("正在分析 JD 与简历，生成匹配报告...").build());
                JDAnalysis jd = jdAnalyzer.analyze(resolveInput(jdText));
                Resume resume = new Resume();
                resume.setRawText(resolveInput(resumeText));
                ResumeMatchResult r = resumeMatcher.match(jd, resume);
                sendServerMsg(ws.conn, ServerMsg.builder().type("match_report").content(buildMatchReport(jd, r)).build());
            } catch (Exception e) {
                log.warn("[WS] 匹配自检失败: {}", e.getMessage());
                sendServerMsg(ws.conn, ServerMsg.builder().type("error").message("匹配报告生成失败，请稍后重试").build());
            }
        });
    }

    private String buildMatchReport(JDAnalysis jd, ResumeMatchResult r) {
        StringBuilder sb = new StringBuilder();
        double score = Math.max(0, Math.min(100, r.getOverallScore()));
        String grade = score >= 85 ? "A" : score >= 70 ? "B" : score >= 60 ? "C" : "D";
        sb.append("**匹配总分**：").append(String.format("%.0f", score)).append("/100（").append(grade).append("）\n");
        sb.append("**目标岗位**：").append(emptyOr(jd.getPosition(), "未知")).append("\n");
        sb.append("**经验要求**：").append(emptyOr(jd.getExperienceLevel(), "未标明")).append("\n\n");

        List<ResumeMatchResult.SkillMatch> skills =
                r.getSkillMatch() == null ? Collections.emptyList() : r.getSkillMatch();
        int reqTotal = 0, reqHit = 0, prefTotal = 0, prefHit = 0;
        for (ResumeMatchResult.SkillMatch s : skills) {
            boolean ok = s.isMatched() || s.getMatchScore() >= 60;
            if (s.isRequired()) { reqTotal++; if (ok) reqHit++; }
            else { prefTotal++; if (ok) prefHit++; }
        }
        int reqPct = reqTotal == 0 ? 100 : (int) Math.round(reqHit * 100.0 / reqTotal);
        int prefPct = prefTotal == 0 ? 0 : (int) Math.round(prefHit * 100.0 / prefTotal);

        sb.append("## 能力维度得分\n");
        sb.append("| 维度 | 得分 |\n|---|---|\n");
        sb.append("| 必备技能命中 | ").append(reqPct).append(" |\n");
        sb.append("| 加分技能命中 | ").append(prefPct).append(" |\n");
        sb.append("| 综合匹配 | ").append(String.format("%.0f", score)).append(" |\n\n");

        sb.append("## 技能逐条对照\n");
        if (skills.isEmpty()) {
            sb.append("- 未获得技能级对照数据\n");
        } else {
            for (ResumeMatchResult.SkillMatch s : skills) {
                String tag = (s.isMatched() || s.getMatchScore() >= 60) ? "[命中]" : s.getMatchScore() >= 30 ? "[部分]" : "[缺口]";
                String req = s.isRequired() ? "必备" : "加分";
                sb.append("- ").append(tag).append(" **").append(emptyOr(s.getSkillName(), "未知技能")).append("**（").append(req).append("）");
                sb.append(String.format("%.0f", s.getMatchScore())).append("分");
                if (s.getEvidence() != null && !s.getEvidence().isEmpty()) sb.append(" — ").append(s.getEvidence());
                sb.append("\n");
            }
        }
        appendList(sb, "优势", r.getStrengths(), 4);
        appendList(sb, "风险与不足", r.getWeaknesses(), 4);

        List<String> gaps = new ArrayList<>();
        for (ResumeMatchResult.SkillMatch s : skills) {
            if (s.isRequired() && !s.isMatched() && s.getMatchScore() < 60) gaps.add(s.getSkillName());
        }
        sb.append("## 建议\n");
        if (!gaps.isEmpty()) sb.append("- 优先补齐必备项：").append(String.join("、", gaps)).append("\n");
        sb.append("- 面试重点准备：");
        if (r.getFocusAreas() != null && !r.getFocusAreas().isEmpty()) {
            sb.append(String.join("；", r.getFocusAreas().subList(0, Math.min(4, r.getFocusAreas().size()))));
        } else {
            sb.append("围绕 JD 必备技能深挖");
        }
        sb.append("\n");
        return sb.toString();
    }

    private void appendList(StringBuilder sb, String title, List<String> items, int max) {
        sb.append("## ").append(title).append("\n");
        if (items == null || items.isEmpty()) { sb.append("- 无\n"); return; }
        int n = Math.min(max, items.size());
        for (int i = 0; i < n; i++) sb.append("- ").append(items.get(i)).append("\n");
    }

    private static String emptyOr(String s, String dflt) {
        return (s == null || s.trim().isEmpty()) ? dflt : s.trim();
    }

    private void sendServerMsg(WebSocketSession session, ServerMsg msg) {
        try {
            if (session.isOpen()) {
                String json = objectMapper.writeValueAsString(msg);
                session.sendMessage(new TextMessage(json));
            }
        } catch (Exception e) {
            log.error("[WS] 发送消息失败: {}", e.getMessage());
        }
    }

    /** 格式化题库解析的校验失败详情（与 Go formatParseErrors 一致），无错误返回 null（NON_NULL 不序列化） */
    private String formatParseErrors(List<QuestionParser.ParseError> errs) {
        if (errs == null || errs.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (QuestionParser.ParseError e : errs) {
            sb.append(String.format("#%d: %s%n", e.getIndex(), e.getReason()));
        }
        return sb.toString();
    }

    private String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            return input.hashCode() + "";
        }
    }
}
