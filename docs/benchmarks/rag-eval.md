# RAG 离线检索评估

## 数据来源

- 报告：`MirrorAgent-java/data/eval/reports/eval_report_20260614_151045.json`
- 数据集：`MirrorAgent-java/data/eval/dataset_v1.json`
- 样本数：50
- 运行时间：2026-06-14 15:10:45

## 配置

| 配置项 | 值 |
|---|---|
| EmbeddingModel | text-embedding-v3 |
| VectorDim | 1024 |
| VectorTopK | 20 |
| BM25TopK | 20 |
| RerankerType | cross-encoder |
| RerankTopN | 20 |

## 实测指标

| 指标 | 值 |
|---|---:|
| Recall@10 | 0.7833 |
| Recall@20 | 0.8567 |
| MRR | 1.0000 |

## 说明

该结果来自 50 条离线标注样本，用于比较检索链路在当前数据集上的召回表现。它不是线上流量指标，也不是岗位与简历匹配的准确率。
