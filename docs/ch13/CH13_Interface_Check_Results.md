# Chapter 13 接口复核结果

**上一轮完整回归代码** `f4d250e4d9a31d11a3aa1209d17645e261388e59`。本轮补测代码 0c8d527c782d7e8af5be4eef1e56c2e415c967e8。复核覆盖 15 个接口、60 项确认，结果为 **50 PASS、10 PARTIAL、0 FAIL**。统计只针对最终矩阵。历史失败和中间修复失败独立保留。完整逐行记录见 [interface_verification.csv](interface_verification.csv)，其中包含输入、预期、实际、测试名、证据、版本及每一项的剩余差异。

## 仓库与版本

初检位于 ch13/integration-evidence，HEAD 为 457cc893eee5484153f82ff8150d6e0e68ff77d8。基线 0143042813483ed7f3c00f1e257f2e8b91df672d 与上一轮实测版本 d1da058a1fc7975c0520fa0377eb3beeafc5eb2f 均可解析。指定的三份 CSV、contracts/api-v1.yaml 与 evidence/ch13/2026-12-06/ 全部存在。12 月 6 日原交付的 final/ 证据与原报告对应 d1da058；同日较早的复测分别对应其 evidence_manifest.json 所列版本。此前的 12 月 5 日证据保持原有版本。初检时已有 CLRNet 文件模式修改、三个项目文档、verification/pages/、verification/project-running.png 及未签署供应表 docs/ch13/supplier_acceptance.md。这些改动未纳入本轮提交。

课程远端 team10 为 sysen5151-fall2026/Team10，个人远端 origin 为 ZHANGYUTING02/5151DriveScope_Live。只读核对显示两者 main 均为 0143042，课程仓库的 ch13/integration-evidence 为 d1da058。本轮没有 push。报告在本地应写明实测 f4d250e4d9a31d11a3aa1209d17645e261388e59，并将公开仓库的旧提交明确标识为上一轮材料。待发布并读回确认后再引用新提交的 GitHub 永久链接。[公开的旧测试代码](https://github.com/sysen5151-fall2026/Team10/commit/d1da058a1fc7975c0520fa0377eb3beeafc5eb2f)

## 实测和修复

- 单帧真实图像、三帧 MJPG 和 30 次串行图像作业分别测量。30/30 成功，最大 0.271 秒；样例生成与两个视觉模式的合计进程峰值 RSS 为 462077952 字节。RSS 包含解释器和模型启动，不能解读为单请求增量。视频未发现相同的 60 秒验收定义。
- 黑图假回答隔离 10/10 检查点通过。真实 Gemma 浏览器流程 5/5 通过，用时 53.510 秒。两者分别记录于 verified/quarantine/ 和 verified/live/。模型内容真实性仍需独立复核。
- IF12 将有分析任务的非内建媒体视为治理对象。ARCHIVED 表示原位逻辑归档；EXPORT 返回原始媒体与数据库中的任务结果 ZIP；DELETE 决定先写库，再清理原件、结果和已生成的导出文件，保留墓碑及独立审计/复核历史。内建数据排除，未链接任务的临时资产沿用到期清理。Admin 授权与该范围属于本轮实现默认值，需由课程模型负责人确认。
- IF09 五角色在同组织和异组织上下文下的列表与 ID 查询共 20 组实测。Driver 样本是任务所有者，另测共享资产上其他人的任务。扩展矩阵记录每个代表性受控动作的角色条件及实际 HTTP 响应。[权限矩阵](role_resource_matrix.csv)
- IF13 保留当前版本成功事件和经过 MVC 的拒绝事件。历史审计行没有被追填。IF15 已在真实 ResearchLab 页面中阻断轮询并按保留的 ID 读回成功任务，另有组件故障测试与真实 Driver 浏览器证据。
- DEF-13 至 DEF-19 记录重复审核单、已确认任务在突然断电式终止后消失、处置工作流缺失、存储失败返回错误身份状态、过期候选仍可见、真实 socket 超时未捕获和 bbox 类型契约缺口。修复前的输出保存在 evidence/ch13/interface-recheck-01/。另有一次运行驱动在 Maven 重打包期间启动 JAR，提前退出；保留 quarantine/backend-before.log，之后从完成打包的 JAR 顺序重跑通过。

## 60 项结果


| Interface | A · Format | B · Faults | C · Time / volume | D · Ownership |
| --- | --- | --- | --- | --- |
| IF01 Perception Exchange | PASS | PASS | PARTIAL | PASS |
| IF02 Scene Dynamics | PASS | PASS | PASS | PASS |
| IF03 Risk Exchange | PASS | PASS | PASS | PASS |
| IF04 Evidence Exchange | PASS | PASS | PASS | PASS |
| IF05 Review Evidence | PASS | PASS | PASS | PASS |
| IF06 Evaluation Evidence | PASS | PASS | PARTIAL | PASS |
| IF07 Review Workflow | PASS | PASS | PASS | PASS |
| IF08 Model Release Gate | PASS | PASS | PARTIAL | PASS |
| IF09 Access and Control | PASS | PASS | PARTIAL | PASS |
| IF10 Perception Control | PASS | PASS | PARTIAL | PASS |
| IF11 Risk Control | PASS | PASS | PARTIAL | PASS |
| IF12 Evidence Lifecycle | PASS | PASS | PARTIAL | PASS |
| IF13 Review Governance | PASS | PASS | PARTIAL | PASS |
| IF14 Experiment Governance | PASS | PASS | PARTIAL | PASS |
| IF15 Research Workflow | PASS | PASS | PARTIAL | PASS |

## 剩余事项逐项说明


| 接口 | 实际运行范围 | 未决验收条件 |
|---|---|---|
| IF01 | 30/30 valid serial jobs; median 0.1399 s, p95 0.1695 s, maximum 0.2708 s. Exact lower bound 0.904966. Combined fixture-process peak RSS 462077952 bytes. AVI and photo completed. | VR14.6 image limit (60 s, 30/30) met in this specified reconstruction. Original protocol file identity and a video latency limit were not established; video 验收标准待确认. |
| IF06 | Two results persisted; changed fields: elapsedSeconds, timing. HTTP durations recorded per request. | 验收标准待确认 — no numerical latency or volume acceptance limit identified for this exchange. |
| IF08 | All role-specific HTTP durations and request IDs recorded in the governance run. | 验收标准待确认 — no numerical latency or volume acceptance limit identified for this exchange. |
| IF09 | 344 response bytes in 2.504 ms (MockMvc). All 20 observations in matrix. | 验收标准待确认 — no numerical latency or volume acceptance limit identified for this exchange. |
| IF10 | 2534.991 ms; 6549796 checkpoint bytes. OS caches uncontrolled. | 验收标准待确认 — no numerical latency or volume acceptance limit identified for this exchange. |
| IF11 | 0.799 ms; 373 serialized status bytes. | 验收标准待确认 — no numerical latency or volume acceptance limit identified for this exchange. |
| IF12 | 75 response bytes in 5.242 ms (MockMvc). 74 response bytes in 9.708 ms (MockMvc). | 验收标准待确认 — no numerical latency or volume acceptance limit identified for this exchange. |
| IF13 | 1569 response bytes in 13.249 ms (MockMvc). | 验收标准待确认 — no numerical latency or volume acceptance limit identified for this exchange. |
| IF14 | Governance suite duration 56.836 s includes other work; individual HTTP times recorded separately. | 验收标准待确认 — no numerical latency or volume acceptance limit identified for this exchange. |
| IF15 | Vue timings are component-test measurements; actual MS2 HTTP times and results are recorded separately. | 验收标准待确认 — no numerical latency or volume acceptance limit identified for this exchange. |

## 模型交付

本轮基于仓库内项目 814 的 2026-12-06 XML 核对，未写入在线 Innoslate。建议更新的原生实体、连接、职责与待决规则见 [D1–D9 差异记录](divergence_records.md)。§13.6、Table 4、§13.11 的英文替换稿见 [报告用稿](Report_13_6_Table4_13_11.md)。可复核的 SHA-256、测试提交、时间记录和日志索引在本轮 evidence_manifest.json。

## 证据入口

[最终 22 项 Java 回归](../../evidence/ch13/interface-recheck-01/verified/maven.log) · [33 个 Java 契约场景](../../evidence/ch13/interface-recheck-01/verified/contract.log) · [33 个 OpenAPI 对照](../../evidence/ch13/interface-recheck-01/verified/openapi.log) · [Python JUnit](../../evidence/ch13/interface-recheck-01/verified/python.xml) · [Vue 结果](../../evidence/ch13/interface-recheck-01/verified/vue.log)

[门禁、重放、边界及处置恢复](../../evidence/ch13/interface-recheck-01/verified/governance/run.json) · [真实 provider 超时](../../evidence/ch13/interface-recheck-01/verified/provider-errors.json) · [黑图复核](../../evidence/ch13/interface-recheck-01/verified/quarantine/steps.json) · [真实模型运行](../../evidence/ch13/interface-recheck-01/verified/live/run.json)

[真实 Driver 截图](../../evidence/ch13/interface-recheck-01/verified/live/driver.png) · [重启后复核截图](../../evidence/ch13/interface-recheck-01/verified/live/review-after-restart.png) · [ResearchLab 丢失轮询](../../evidence/ch13/interface-recheck-01/verified/research-browser/poll-error.png) · [同一实验恢复](../../evidence/ch13/interface-recheck-01/verified/research-browser/restored-snapshot.png)

现有 20 项缺陷，18 项关闭。主因分布为代码 12、接口规范 4、需求 3、集成步骤 1。

[本轮测试证据](../../evidence/ch13/local-closure-02/final/run.json)
