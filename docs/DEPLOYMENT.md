# MirrorAgent 公网部署与内测上线

本文给出一套适合单机内测的部署路径。当前架构适合一台 4C8G 的 Linux 服务器，不建议在获得稳定流量前引入 Kubernetes。

## 1. 上线前结论

- 推荐架构：云服务器 + Docker Compose + 宿主机 Nginx + HTTPS。
- 服务器只对外开放 `22/80/443`，MySQL、Redis、Milvus、MinIO、后端和前端容器端口都不直接暴露到公网。
- `docker-compose.prod.yml` 会把前端绑定到 `127.0.0.1:8080`，由宿主机 Nginx 反向代理。
- 简历和 JD 属于敏感个人信息。正式对外开放前，应准备隐私政策、用户协议、数据删除渠道和模型调用说明。
- 中国大陆服务器使用域名公开提供服务通常需要 ICP 备案；面向公众提供生成式 AI 服务还可能涉及算法备案和内容安全要求，请以云厂商及专业机构意见为准。

## 2. 服务器准备

建议配置：

- Ubuntu 22.04/24.04，4 核 8G，100GB 以上 SSD。
- 一个已解析到服务器公网 IP 的域名，例如 `interview.example.com`。
- 已开通并充值 DashScope，设置预算和告警。

安装依赖：

```bash
sudo apt update
sudo apt install -y git nginx docker.io docker-compose-plugin certbot python3-certbot-nginx
sudo systemctl enable --now docker nginx
```

配置防火墙：

```bash
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow OpenSSH
sudo ufw allow 'Nginx Full'
sudo ufw enable
sudo ufw status
```

云厂商安全组同样只开放 `22/80/443`。

## 3. 配置生产环境变量

```bash
cd /opt
sudo git clone https://github.com/aroura-dev/ai-interview-coach.git
cd ai-interview-coach/MirrorAgent-java
cp .env.production.example .env.production
chmod 600 .env.production
nano .env.production
```

至少替换以下值：

- `DASHSCOPE_API_KEY`
- `JWT_SECRET`，使用 `openssl rand -hex 32`
- `REDIS_PASSWORD`
- `MYSQL_ROOT_PASSWORD`
- `MYSQL_APP_PASSWORD`
- `MINIO_ACCESS_KEY`
- `MINIO_SECRET_KEY`
- `CORS_ALLOWED_ORIGINS` 和 `WS_ALLOWED_ORIGINS`，填写正式域名，例如 `https://interview.example.com`

不要提交 `.env.production`，不要使用示例中的 `replace-me`。

## 4. 启动和验收

先验证 Compose 配置：

```bash
docker compose --env-file .env.production -f docker-compose.prod.yml --profile app config --quiet
```

构建并启动：

```bash
docker compose --env-file .env.production -f docker-compose.prod.yml --profile app up -d --build --wait
docker compose --env-file .env.production -f docker-compose.prod.yml --profile app ps
```

服务器内部检查：

```bash
curl -I http://127.0.0.1:8080
curl -fsS http://127.0.0.1:8080/health
curl -fsS http://127.0.0.1:8080/actuator/health
```

常见日志命令：

```bash
docker compose --env-file .env.production -f docker-compose.prod.yml --profile app logs -f backend
docker compose --env-file .env.production -f docker-compose.prod.yml --profile app logs -f frontend
```

## 5. 模型用量、费用与商业化

生产环境需要填写：

```dotenv
LLM_USAGE_TRACKING_ENABLED=true
LLM_INPUT_PRICE_PER_MILLION=按 DashScope 控制台当前输入单价填写
LLM_OUTPUT_PRICE_PER_MILLION=按 DashScope 控制台当前输出单价填写
DAILY_INTERVIEW_LIMIT=5
TZ=Asia/Shanghai
```

- `LLM_INPUT_PRICE_PER_MILLION` 和 `LLM_OUTPUT_PRICE_PER_MILLION` 的默认值均为 `0`。未填写时系统仍记录真实 Token 和耗时，但 `estimatedCost` 为 `0`。
- `DAILY_INTERVIEW_LIMIT=0` 表示不限制；公开内测建议保持 `5` 左右。
- 单用户用量接口为 `GET /api/usage/summary?days=30`，需要 Bearer JWT。
- 平台总用量可在 MySQL 中查询：

```sql
SELECT
  COUNT(*) AS calls,
  SUM(total_tokens) AS total_tokens,
  ROUND(SUM(estimated_cost), 4) AS estimated_cost,
  ROUND(AVG(duration_ms), 1) AS avg_duration_ms
FROM llm_usage_records
WHERE created_at >= NOW() - INTERVAL 30 DAY;
```

如果后续调整模型单价，历史记录不会被重新计算。变更单价后应记录生效时间。

商业化配置：

```dotenv
BILLING_MOCK_PAYMENT_ENABLED=false
BILLING_ADMIN_TOKEN=至少32位随机管理令牌
BILLING_ORDER_EXPIRATION_MINUTES=30
BILLING_PRICE_SINGLE_FEN=990
BILLING_PRICE_PACK5_FEN=3900
BILLING_PRICE_PACK20_FEN=12900
```

- 用户先使用每日免费额度，额度用完后自动扣减套餐面试次数。
- 用户通过 `POST /api/billing/orders` 创建订单，套餐价格以“分”为单位保存。
- 当前默认是人工核销模式。用户付款后，管理员调用：

```bash
curl -X POST "https://你的域名/api/admin/billing/orders/<订单号>/confirm" \
  -H "X-Admin-Token: 你的BILLING_ADMIN_TOKEN"
```

- `BILLING_MOCK_PAYMENT_ENABLED` 只能用于开发测试，生产环境必须为 `false`。
- 接入微信支付或支付宝时，保留订单和钱包表，新增支付创建接口及验签回调，回调成功后调用同一套幂等入账逻辑。

## 6. 配置 Nginx 和 HTTPS

回到仓库根目录：

```bash
cd /opt/ai-interview-coach
sudo cp deploy/nginx/mirror-agent.conf /etc/nginx/sites-available/mirror-agent
sudo sed -i 's/interview.example.com/你的域名/g' /etc/nginx/sites-available/mirror-agent
sudo ln -sf /etc/nginx/sites-available/mirror-agent /etc/nginx/sites-enabled/mirror-agent
sudo rm -f /etc/nginx/sites-enabled/default
sudo nginx -t
sudo systemctl reload nginx
```

申请证书：

```bash
sudo certbot --nginx -d 你的域名
```

最终访问：

```text
https://你的域名
```

Nginx 模板已包含登录接口限流、API 限流和单 IP WebSocket 连接数限制。若内测用户量增加，需要根据实际并发调整限制。

## 7. 数据备份

至少每天备份 MySQL：

```bash
mkdir -p /opt/mirror-agent-backups
cd /opt/ai-interview-coach/MirrorAgent-java
docker compose --env-file .env.production -f docker-compose.prod.yml exec -T mysql \
  sh -c 'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction --routines --triggers mirror_agent' \
  > /opt/mirror-agent-backups/mysql-$(date +%F-%H%M).sql
```

Milvus 和 MinIO 使用 Docker volume。生产环境建议启用云盘快照，或在低峰期停止写入后备份以下 volume：

- `mirror-agent-prod_milvus_data`
- `mirror-agent-prod_minio_data`
- `mirror-agent-prod_mysql_data`
- `mirror-agent-prod_redis_data`

备份文件应加密并保存在不同于服务器的位置，同时实际验证恢复流程。

## 8. 上线后必须观察的指标

- 注册数、登录成功率和登录失败率。
- 开始面试人数、完成面试人数、完成率。
- 单场面试的模型输入/输出 Token、Embedding 和 Rerank 调用量。
- 单场平均模型成本和单用户月度成本。
- WebSocket 断线率、首题响应时间、报告生成时间、后端错误率。
- 用户次日/七日回访率、复习计划打开率和付费意愿。
- 拒绝请求数、限流命中数、上传失败数和异常大文件数。

系统已经具备订单、钱包、额度流水、人工核销和模拟支付能力；但真实微信/支付宝扣款仍需商户资质、支付回调验签和生产密钥，不要把“已有商业化底座”写成“真实支付已上线”。

## 9. 回滚

镜像和 Compose 均在服务器本地构建。回滚时切换到上一版 Git 提交后重新构建：

```bash
cd /opt/ai-interview-coach
git log --oneline -n 5
git checkout <上一个稳定提交>
cd MirrorAgent-java
docker compose --env-file .env.production -f docker-compose.prod.yml --profile app up -d --build --wait
```

数据库结构由 Flyway 管理，Hibernate 仅执行结构校验。涉及表结构变更时新增 `V2__*.sql` 等版本化迁移，先备份数据库并在测试库验证，再发布应用。
