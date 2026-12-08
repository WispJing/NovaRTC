# Hermes 控制与临时状态边界

## 持久控制

- `hermes_control`：每个 environment + botId + chatId 一个文档，复合作用域编码为 `_id`，利用 MongoDB 自带 `_id` 唯一索引；保存功能开关、随机 UUID generation、memoryBlocked、UTC updatedAt。
- `hermes_privacy`：再加 userId 的 `_id`；保存 optout。**不创建 TTL 索引、不自动清除此同意状态**。两个集合均需持久化、备份、最小权限账号；集合/字段类型读取错误不能当作“没有拒绝”。没有引入 MySQL 表或生成代码。
- 配置群白名单及功能开关是上界，Mongo 只能缩小授权。控制文档确实不存在时采用配置初始开关，generation 返回固定 `0`；被动插话同样以配置 `im.hermes.groups.<chatId>.passive-enabled` 为准：置 true 即刻生效，不再额外要求 Mongo 里有同意记录；授权经理可用 `PUT /policy {"passiveEnabled":false}` 现闭环掉，Mongo 只承担收窄。Mongo 不可用时直接失败，不回退配置默认同意。
- policy更新与隐私控制使用UUID，旧任务发送/记忆写入前必须重新比较generation。清空先beginMemoryClear，持久屏蔽、generation与operation token在同次Mongo更新生效；sidecar确认逻辑删除后，finishMemoryClear按operation做CAS解除。独立Redis控制锁串行化记忆操作，owner失效不解除屏蔽。删除失败保持屏蔽，policy将memoryRead/memoryWrite都设为false。
- opt-out与恢复都先beginPrivacy持久true及operation token，跨服务成功后finishPrivacy按token CAS到最终状态；旧操作回调不能覆盖新请求。在途记忆写入重新查询当前opt-out及群generation，不能只依赖入队快照。
- 群记录没有 owner/role。平台管理员用 ImUser.isAdmin 判断；配置 managerIds 仅是委托名单，普通委托经理必须仍是群成员。成员表 groupId 指向群记录主键，不是 chatId。
- policy HTTP提供GET/PUT，另有独立memory控制器提供本人记忆/隐私/清空接口；身份取现有UserContextHolder，policy GET需群成员，PUT需manager。返回 DTO 不含 managerIds、密钥或供应商配置。现有 WebMvcConfig 的 `/api/**` TokenInterceptor 已涵盖 `/api/hermes/**`，未改变原有拦截器规则。

## Redis 状态

- 所有群状态隔离 environment + botId + chatId，消息及查询使用 SHA-256 避免键中出现原始文本。全局预算隔离 environment + botId；共同 Redis hash tag 支持全局/群双预算单个 Lua 脚本原子扣减（相应机器人状态集中于同一 Cluster slot）。
- event 去重 TTL 为 48 小时。此边界外以及入站内存任务丢失不承诺恢复或 exactly-once。
- 执行锁为随机 owner + 固定 leaseSeconds；leaseSeconds 必须大于 deadlineSeconds。释放先校验 owner，owns 原子校验 owner 及剩余 TTL > 1 秒，不续租。调用方在外部调用前及发送前检查 owns、deadline、群权限和 generation；锁无法提供跨 Redis/Mongo/投递的分布式事务。
- **预算 units 是部署者定义的调用权重，不是真实货币价格，不是供应商 token/费用结算。** 每个付费阶段调用前必须 reserve，global/group UTC 每日额度原子保守预扣，不返还。小时直接/被动消息额度分别保守预扣，不因发送失败返还。Lua 使用 Redis TIME 校验 UTC 桶，不允许跨日/小时边界使用过期桶。超出 Lua 精确整数范围的预算直接拒绝，不做近似计数。
- Redis 故障时去重/锁/预算/配额返回拒绝，cooling 返回 true；不会使用各实例本地预算继续回复。可选缓存/情绪读取故障只回空缓存/neutral，不构成调用授权。
- replied 原子写冷却、接续和情绪。Followup.turns 是剩余轮数：直接提问重置，同一目标的被动接续扣一轮；是否话题相关由应用层决定。直接提问可跳过被动冷却，但不能跳过预算/小时配额。
- 情绪只接受 neutral/happy/curious/concerned/calm，TTL 30 分钟后回 neutral；不是渐进衰减算法。接续 TTL 使用 followupSeconds。
- 搜索缓存包含群作用域、规范化查询及供应商 endpoint/depth/结果数/raw-content/正文长度选项，TTL 取配置与 60 秒的较小值（0 关闭），单项最多 64K 字符。本 API 不接收语言/时间范围参数；未来新增这些选项时必须纳入 key。

## 验证状态

按用户要求不新增测试方法，本轮新增测试文件已移除。未运行编译、测试或linters；真实Redis并发/Lua、Mongo持久化与登录HTTP联调仍待操作者验收。
