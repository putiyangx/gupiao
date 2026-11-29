# A股智策终端：个人交易教练第一阶段

## 目标与边界

用户是投资新手，希望软件辅助真实交易，逐步形成自己的正向交易系统。第一阶段把「观察行情」接到「事前计划 → 如实记成交 → 事后复盘 → 查看样本」，让规则、执行与结果可以分别检验。正向不等于保证盈利，也不以提高交易频率或追涨榜点击率为目标。

本轮由助手根据用户“你来优化这个项目”的授权选择范围：沿用 Kotlin/Compose、Ktor、SQLite，交付隔离分支和可审查的改动；不修改生产数据、不合并主分支、不部署、不连接券商、不代下单。既有自选、持仓快照、提醒与盘前研究继续工作。

## 路线选择

评估了继续扩充指标和行情榜单、先接大模型推荐、先补计划与复盘三种路线。选择第三种：已有行情足以提供观察入口，但没有事前依据、成交成本和复盘样本时，无法判断某个方法是否适合用户。大模型研究可在后续接到同一证据与记录基础上。

## 本轮用户流程

1. 默认进入交易教练，先看到待执行计划、进行中交易和待复盘记录；保留所有原功能入口。
2. 新建计划，默认「模拟练习」，用户明确切换才记为「实盘记录」。用直白问题收集证券、想验证的做法、为什么买、证据或来源、什么情况说明判断错了、计划买价、止损参考价、计划股数、可承受亏损。目标卖价可不填。
3. 保存前说明计划风险 = (买价 − 止损参考价) × 计划股数；这是假设能在该价退出的估算。预算、止损和股数由用户填写，不替用户指定风险偏好。超过预算的计划拒绝保存，并给出可理解的原因。
4. 计划保存后保持原样。未录入成交的计划可取消并重新建立；不允许事后把原理由和风险预算改成“当时就这样想”。
5. 按券商实际成交手工记录买卖时间（北京时间）、价格、数量、总费用。费用可留空表示尚未核实，明确填写 0 才代表确认零费用。支持分批买入卖出；禁止先卖后买、超过剩余股数和倒序追加成交。记录模块只记账，不声称验证了所有交易所规则或真实可成交性。
6. 更正错误可撤销最近一条有效成交，必须填写原因，保留原记录；每次成交变更会让旧复盘失效，需重新复盘。相同请求重试不能重复记账；相同请求编号换内容返回冲突。
7. 全部卖出后填写是否按计划执行（是/部分/否/不确定）、学到了什么、下次只改哪一条规则。亏损不自动判定为错误，盈利不自动判定为正确。
8. 可为分红送转、记录不完整等特殊交易填写排除原因，保留记录但不纳入统计；可明确清空原因恢复纳入。
9. 任意有效成交都可补录或更正费用，填写原因并保留每次修改。费用变动也增加成交修订号并使原复盘失效。复盘保存时须校验页面看到的修订号，跨端更正后拒绝旧复盘（409）并保留草稿。

## 统计口径

- 模拟与实盘全程分开。已取消/未交易/未清仓记录不计入已完成交易结果。
- 每次计划对应一次从空仓到空仓的完整过程；清仓后不能再次追加买入，需新计划。
- 净盈亏 = 全部卖出金额 − 全部买入金额 − 全部实际费用。只要任一有效成交费用未知，净盈亏与相关统计显示未知，不能当作 0。
- 原计划风险作为固定 R 分母；R 是净盈亏相当于几份原计划风险，不是胜率或未来收益预测。事后补写计划的 R 不进入规则验证指标。
- 计划创建时间晚于首次有效成交时间，标记「事后补录」。这类记录仍可显示完整净盈亏，但不计入事前纪律执行率。
- 执行率只统计有有效复盘、事前制定计划且未排除的已完成交易；分母和缺失数必须显示，不把缺复盘算作遵守。
- 执行率 = YES / (YES + PARTLY + NO)；UNSURE 单列，不进入已判断分母。实际盈亏与是否遵守分别展示。“做法”只是用户标签，修改规则应使用新标签或版本，不能把分组均值解释成已验证优势。
- 展示完成数、净结果有效样本数、待复盘数、费用待核实数、排除数、事后补录数、净盈亏合计/平均、胜/负/平手、胜率和按“想验证的做法”分组的样本净结果。
- 空样本显示“暂无样本”；小样本只描述现有记录，始终提示“尚不能证明长期有效”，不设置一个神奇笔数就宣称有效。
- 不自动把旧的持仓快照变造成交，也不把新日志成交重复同步到旧持仓。两个入口清楚说明各自口径。

## 接口契约

公共 DTO 放在 `shared/.../domain/journal/JournalModels.kt`，金额通过十进制字符串传输，计算使用 BigDecimal。时间为 epoch 毫秒，界面按 Asia/Shanghai 显示。

`TradePlanInput(clientId, mode, symbol, name, method, rationale, invalidation, entryPrice, stopPrice, plannedShares, riskBudget, evidence="", targetPrice=null)`。
`TradeFillInput(clientId, side, quantity, price, fees, executedAt, note="")`。fees 可空；mode 为 PAPER/LIVE；side 为 BUY/SELL。
`TradeReviewInput(followedPlan, lesson, nextRule, ledgerVersion)`；followedPlan 为 YES/PARTLY/NO/UNSURE。
`TradeFeeInput(clientId, fees, reason)`。
`JournalFeeChange(id, clientId, previousFees, fees, reason, recordedAt)`。
`JournalFill(id, input, recordedAt, voidedAt=null, voidReason=null, effectiveFees=null, feeChanges=[])`。input.fees 保持原记录，effectiveFees 为计账使用的当前费用。
`JournalReview(input, recordedAt)`。
`JournalPlan(id, input, createdAt, status, plannedRisk, remainingShares, netPnl, rMultiple, retrospective, observations, fills, review, exclusionReason, ledgerVersion)`。status 为 PLANNED/OPEN/CLOSED/CANCELLED；净盈亏只在清仓且费用完整时提供，R 仅在事前计划提供；observations 是基于实际记录的中文事实提示。成交时间不得晚于服务端当前时间，等时分笔按记录序号排序。界面用北京时间到秒，先后顺序不足以证明事前计划时按事后补录处理。
`JournalMethodStats(method, sampleCount, totalNetPnl, averageNetPnl)`。
`JournalStats(closedCount=0, netSampleCount=0, missingFeesCount=0, pendingReviewCount=0, excludedCount=0, retrospectiveCount=0, winCount=0, lossCount=0, breakevenCount=0, totalNetPnl=null, averageNetPnl=null, winRatePct=null, prospectiveReviewedCount=0, followedPlanCount=0, partlyFollowedCount=0, notFollowedCount=0, unsureReviewCount=0, disciplineRatePct=null, methodStats=[])`。
`JournalSnapshot(mode="PAPER", plans=[], stats=JournalStats())`。

鉴权、CSRF 沿用现有 `/api/v1` route 插件。读响应是上述 JSON，不增加 envelope。

- GET `/api/v1/journal?mode=PAPER|LIVE` → JournalSnapshot；缺省 PAPER，非法值 400。
- POST `/api/v1/journal/plans`，TradePlanInput → `{id}`。
- POST `/api/v1/journal/plans/{id}/fills`，TradeFillInput → `{id}`。
- POST `/api/v1/journal/plans/{id}/fills/{fillId}/void`，`{reason}` → `{}`。
- POST `/api/v1/journal/plans/{id}/fills/{fillId}/fees`，TradeFeeInput → `{}`。
- POST `/api/v1/journal/plans/{id}/review`，TradeReviewInput → `{}`；仅清仓可复盘。
- POST `/api/v1/journal/plans/{id}/cancel` → `{}`；仅无有效成交时可取消。
- POST `/api/v1/journal/plans/{id}/exclusion`，`{reason}` → `{}`；空字符串表示明确恢复统计。

`JournalStore(store: Store, clock: () -> Long = System::currentTimeMillis)` 提供 `snapshot(mode: String)`、`createPlan(JsonObject): Long`、`addFill(planId, JsonObject): Long`、`voidFill(planId, fillId, reason)`、`updateFees(planId, fillId, JsonObject)`、`saveReview(planId, JsonObject)`、`cancelPlan(planId)`、`setExclusion(planId, reason)`。事务与 SQLite 连接沿用 Store，不另开相互竞争的写连接。迁移必须保留 version 1 现有业务和凭据。

## 界面与新手文案

Android 新增独立教练页和主入口，交易操作复用账号生命周期和请求层。菜单控制宽度，资讯/设置等保留可达入口。网页新增“交易教练”管理页，并从总览给出明显入口；表单适配手机。两端均提供计划、成交、复盘和统计；网络失败保留表单，成功后才关闭，提交期间禁用重复点击。重试保留 clientId，改动载荷则换 clientId。

对旧功能做小范围校正：榜单“主力成交额”改为“成交额排行”，“回调低吸关注”改为“跌幅观察”；策略生成器保留本地规则，页面清楚写“规则观察示例”，去掉会被误读成预测准确率的置信度展示，不把“建议买入”作为教练结论。不增加新的模型依赖。

## 验收与后续

本轮验收是真正从新建计划走到成交、清仓、复盘、统计的闭环，含重试、缺费用、事后计划、更正和老库迁移测试。后续另行迭代：券商流水导入与对账、公司行动处理、规则版本和持续样本检验、研究证据卡、基于来源的 Agent 解释、交易日历和推送通道。

设计依据包括已检查的原仓库与上交所投教资料： https://edu.sse.com.cn/college/required/risk2/ 。本轮不预置证券推荐或盈利承诺。
