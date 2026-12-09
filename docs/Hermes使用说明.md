# Hermes 群聊智能体：部署、配置与运行边界

## 交付状态

已实现首期后端与 Mem0 Docker 部署配置；Hermes 总开关默认关闭、记忆子功能默认启用。本次全群默认策略变更添加了测试源码，未编译、未运行测试、未启动容器或真实供应商调用。设计文档位于工作区根目录 `docs/AI群聊机器人设计文档.md`，本说明对应实际实现，不把设计中的后续能力当作已经完成。

## 1. 已实现能力

- `server.hermes` 独立分包；持久化后提交内存事件，供应商请求不在 Netty/IM 业务线程执行。
- Redis 共享群窗口（默认静默3秒、最多10秒），以入窗 generation 防止停用再启用后旧任务复活。
- 直接点名、同一用户的语义续问、被动参与；所有群共用 `default-group.passive-enabled`，重启后生效，Mongo 控制可按群收窄。
- 一次 router 调用同时判断参与、搜索和难度；reply/escalate 独立端点与密钥。默认难度阈值0.7；升级模型临时失败可在预算/deadline内降级一次，不做无限重试。
- 人格配置、受限情绪状态（30分钟过期）、JSON 输出校验，拒绝把推理/原始JSON直接发群。
- Tavily 最多一次搜索、五条证据；来源ID由服务端映射成真实URL；查询脱敏及群隔离短缓存。
- Mem0 OSS + Qdrant，真实记忆抽取与向量检索；按环境/机器人/群/说话者隔离；来源消息校验、退出记忆、查询本人、删除本人、管理员清空。
- Mongo 持久群控制/隐私状态；Redis 原子去重、执行锁、消息配额、调用预算；生成后与出站边界重新校验来源、权限、代际、deadline和owner。
- Hermes 出站稳定messageId与Mongo `_id`，同一逻辑回复重试不创建第二条记录；沿用现有群分发与历史展示。
- Actuator/Micrometer调用量、token量、回复类型、阶段错误与耗时指标；日志不记录模型回复或记忆原文。

## 2. 配置后端

主配置导入 `application-hermes.yml`。全局开关 `im.hermes.enabled` 默认 false；开启后，新建和已有有效群均使用 `default-group` 默认策略，不再有群白名单，供应商密钥仍须有效。上线前请审核群范围、默认记忆和被动发言带来的隐私及费用影响，并检查部署配置中是否存在明文凭证。

每档配置完整请求 endpoint，例如 `https://api.deepseek.com/chat/completions`，不是只填写域名。三档可以属于不同厂商，密钥必须与对应endpoint匹配。供应商需支持非流式 Chat Completions 与所选参数；JSON模式由每档 json-mode 控制，不支持时关闭该参数并依赖提示词和服务端严格解析。推理模型若不支持temperature则不配置temperature。首期不支持供应商专属 `max_completion_tokens` 等参数转换，须选择兼容 `max_tokens` 的接口。

变量入口（默认全部回落到 `docker/hermes/.env`，与 Compose 同源，不必重复配置）：
- `HERMES_ENABLED`、`HERMES_ENVIRONMENT`。
- 三档共用 `.env` 的 `LLM_BASE_URL`/`LLM_API_KEY`/`LLM_MODEL`；`endpoint` 由 `LLM_BASE_URL` 追加 `/chat/completions` 得到完整地址，因此 `.env` 里只写基础地址且不要以 `/` 结尾。需分层时用 `HERMES_ROUTER_ENDPOINT/API_KEY/MODEL`、`HERMES_REPLY_*`、`HERMES_ESCALATE_*` 覆盖（三个独立变量组，不是带斜线的单变量名），此时 `*_ENDPOINT` 必须写完整请求地址。
- `HERMES_SEARCH_ENABLED`、`TAVILY_API_KEY`、`TAVILY_ENDPOINT`。
- `HERMES_MEMORY_ENABLED`、`HERMES_MEMORY_API_KEY`（默认取 `.env` 的 `MEMORY_API_KEY`）、`HERMES_MEMORY_BASE_URL`（默认 `http://127.0.0.1:` + `.env` 的 `MEMORY_PORT`，与 Compose 发布端口一致）。
- `HERMES_AUTOMATED_USER_IDS`（默认取 `.env` 的 `BOT_SPEAKER_IDS`）：与记忆服务拒收机器人来源的名单同源。
- `.env` 只允许纯 `KEY=value`：不加引号、不写行内注释、URL 不以 `/` 结尾、逗号列表不加空格，否则 Spring 与 Compose 读到的值会不一致。IDE 启动也可改用运行配置的 Env file。

在部署者配置中设置全群默认值（控制接口中的 chatId 来自会话，不是群号或 groupId）：

```yaml
im:
  hermes:
    default-group:
      enabled: true
      manager-ids: ["受委托的真实群员ID"]
      passive-enabled: true
      wake-mode: HYBRID           # MENTION / PASSIVE / HYBRID
      passive-probability: 0.5
      keywords: [Java, 音乐]
      search-enabled: true
      memory-read: true
      memory-write: true
      time-zone: Asia/Shanghai
      quiet-start: "23:00"
      quiet-end: "08:00"
```

- MENTION：直接点名和已关联语义续问；不被动插入其他话题。
- HYBRID：规则候选+采样+Router判定；PASSIVE：不依赖关键词筛选，仍受采样/预算/节奏限制。
- 直接点名不受被动冷却，但受独立小时配额、预算、权限、安全和并发限制。
- 群主或群管理员可修改本群总开关；平台管理员和配置的委托经理还可管理其他策略及记忆。`manager-ids` 现在是全群共用委托名单，且必须是目标群有效成员；迁移前应审核其跨群管理权限。
- 机器人是配置保留身份，不创建MySQL成员，不显示为真正在线成员。若真实用户ID与botId冲突，停止机器人发言。头像应为空或应用存储桶资源，不填写任意外站头像。

## 3. Mem0 Docker：已并入主Compose

详细镜像、依赖、备份与风险说明见 `docker/hermes/README.md`。

服务统一位于 `docker/docker-compose.yml`：`hermes-memory` 与 `hermes-qdrant` 已移除可选 profile，默认随 `docker compose up -d` 启动；所有新增服务均使用UTC。

由操作者在 `NovaRTC/docker` 执行（本次未执行）：

```bash
# 按 hermes/.env.example 准备私有 hermes/.env，再创建绑定目录。
mkdir -p hermes/data/qdrant hermes/data/memory-state
# Linux初次部署：适配器为非root UID/GID10001，需保证目录可写。
sudo chown 10001:10001 hermes/data/memory-state
docker compose up -d --build hermes-memory hermes-qdrant
```

- 数据位于 `docker/hermes/data/qdrant` 和 `docker/hermes/data/memory-state`。运行数据全部Git忽略，仅跟踪父目录 `.gitkeep`；私有 `.env` 同样忽略，示例文件仍入库。
- Qdrant仅私有网络、不发布宿主端口；记忆HTTP只绑定loopback8088。跨主机或容器连接需自行配置可信网络/TLS。
- 一台记忆服务、一个worker，不能把SQLite实例水平扩容。Java后端可多实例共享同一服务。
- 必须明确配置记忆抽取LLM和Embedding endpoint/key/model/维度；不能只填LLM。Bearer至少32字符，Qdrant独立密钥。
- Java与容器的Bearer同源：容器用 `env_file: ./hermes/.env`，后端用 `spring.config.import` 读同一文件，无需 `--env-file` 或另设变量；记忆服务启动时会拒绝空必需参数，`hermes/.env` 缺失时Compose报错。后端找不到该文件（工作目录不符）时回退到环境变量/默认值，密钥为空则在 `enabled=true` 时启动失败。
- 自托管仍可能把群消息/事实发给外部LLM/Embedding供应商；启用记忆前必须完成告知与数据处理评审。

## 4. 登录后的控制接口

全部路径受现有 `/api/**` TokenInterceptor 保护。登录Token格式沿用项目当前客户端，身份从UserContextHolder获取，不接受请求自报userId。外部返回仍经过现有全局响应封装。

| 方法与路径（前缀 `/api/hermes/groups/{chatId}`） | 请求/说明 |
|---|---|
| GET `/policy` | 群员查看策略，不返回密钥/managerIds |
| PUT `/policy` | 管理员更新可选布尔开关 `enabled/passiveEnabled/searchEnabled/memoryRead/memoryWrite`，不能越过配置上界 |
| GET `/memory/privacy` | 查询本人是否退出与组记忆是否被屏蔽 |
| POST `/memory/privacy` | `{"optOut":true}`退出；`false`恢复仅记未来新消息 |
| GET `/memory/mine` | 查询本群本人仍有效记忆，非无限完整导出 |
| POST `/memory/mine/delete` | `{"confirmation":"DELETE_MY_MEMORY"}`，逻辑删除本人并退出记忆 |
| POST `/memory/clear` | 管理员 `{"confirmation":"CLEAR_GROUP_MEMORY"}`，清空本群逻辑记忆 |

被动插话默认开关位于 `default-group.passive-enabled`；Mongo 每群独立，只能在默认配置上界内关闭或恢复。群主或群管理员可 PUT `{"enabled":false}` 关闭本群，再用 `true` 恢复；平台管理员和委托经理还可控制被动发言等字段。全局关闭或默认配置关闭时，群控制不能绕过上界；旧窗口在代际变更后不会复活。启用不再要求逐群加入白名单，上线前需完成合规评估。

记忆删除操作由独立控制锁串行，Mongo操作token做CAS；失败保留隐私拒绝或组记忆屏蔽，不能由旧请求成功回调覆盖新删除。HTTP完成表示逻辑删除生效，远端物理清理异步完成，备份另受保留期限约束。group clear失败应重试同一控制动作，不手工删除tombstone。

## 5. 存储、预算与恢复边界

- 新增Mongo集合 `hermes_control`、`hermes_privacy`，使用带作用域的 `_id` 唯一性，无TTL，不新增MySQL表。控制/隐私集合必须备份，不得在故障时用空数据重建并默认为同意。
- Redis是去重、锁、窗口和配额的共享状态，故障关闭新AI回复。使用持久化和不淘汰关键状态的实例；各后端需时钟同步。
- 调用budget units是部署者设置的保守权重，按UTC日双额度原子预扣，不等于人民币或实际token账单；失败不退还。记忆写入可包含最多2次LLM和12次Embedding，应合理设置memory-units，真实费用另核对供应商。
- 出站Mongo主键保障记录幂等，不保证WebSocket端到端exactly-once。现有ChatDispatchService内部有无ACK/吞投递异常的实现，当前无法确定每个成员是否收到；首期不自动补发或声称可靠outbox。
- 入站事件内存队列、Redis去重48小时，进程崩溃/任务过期可能丢AI回应；不影响正常IM消息。后续如要求可靠恢复，需持久任务/outbox，不应直接重复调用生成接口。
- 出站前后fence无法替代跨Redis/Mongo/投递事务；首期提供保守取消与稳定ID，不承诺群控制与消息交付的线性一致性。落库后fence失败会将未投递内容标记撤回并清除文本；若数据库同时不可用，需人工检查不确定结果。

## 6. 安全与首期限制

- 普通聊天不会修改配置或执行任意工具；“别插话”等自然语言控制需使用受保护控制接口，本期不直接解析执行。
- 长记忆候选包括“我叫/我名叫/我的名字是/我的名字叫/叫我”以及第一人称偏好和群约定；消息需为3至1500字符，并排除问句、明显秘密、电话号码、邮件、部分转述/假设。候选不等于成功保存：写入异步且依赖队列、权限、预算、Mem0抽取及服务可用性。启发式过滤与提示词不是完整DLP或内容审核。
- “我叫什么”“我的名字是什么”“我是谁”“我喜欢什么”“我的偏好”等会按当前发言者列举本人记忆，不仅依赖语义相似度；形如“小明是谁”的明确问法仅在当前发言者有效记忆与其来源中的明确自我介绍均匹配时优先按本人处理，否则沿用普通路由。其他问法仍依赖语义搜索；所有问法受表达识别、模型理解及截断/数量上限限制，不能保证命中或正确回答。只向模型提供当前发言者的长期记忆；没有可靠证据时不应猜测，也不能因记忆缺失断言初次见面。
- 每条记忆保留唯一人类source；发送前复核已用记忆及短期消息的撤回状态。沉默也可记忆。退出长期记忆不等于禁止本群近期对话作为即时上下文。
- 为保证来源删除安全，Mem0按message/run隔离，首期不跨消息自动合并/更正旧事实；更正旧事实先删除旧记忆或撤回来源再发布新事实。不是已完成的反思/滚动摘要系统。
- 无前端管理页、结构化@、流式、图片/语音理解、主动定时发言；不承诺所有客户端已验证兼容。基础回答使用普通群文本及真实URL。
- 搜索失败不编造当前事实；没有引用证据的搜索生成结果不发送。没有开启搜索时也不会假装已联网。当前仅一般搜索topic，地点/日期不足由模型澄清，专用天气/行情工具不在首期。
- 过程提示默认不发送，避免额外刷屏。模型没有合法reply字段、内容过长、返回推理/JSON或无效引用时保守放弃，不直接发送供应商原文。

## 7. 观察与上线前核对

Actuator默认暴露metrics沿用现有项目配置，新增指标前缀 `hermes.events`、`hermes.replies`、`hermes.failures`、`hermes.pipeline.duration`、`hermes.llm.calls`、`hermes.llm.tokens`、`hermes.memory.writes`。避免把chatId/userId作为高基数指标标签。通过现有metrics接口查看各模型层与错误stage。

旧的 `groups.<chatId>` 配置不再生效，残留非空配置会使启动失败；升级前须迁移为 `default-group`，并审核原本各群不同的授权上界。旧 Mongo 群控制和隐私记录仍以环境、机器人、chatId 为键继续生效。若关闭全局记忆子功能，也须将 `default-group.memory-read` 和 `memory-write` 同时关闭，否则全局启用时配置校验失败。多实例滚动升级时旧版本不能发现新索引窗口，建议停机统一升级；已有未索引的旧窗口可能丢失，正常 IM 消息不受影响。

上线前由操作者核对：无效群零外调、同群多实例只生成一轮、停用再启用旧窗口不复活、生成中撤回不继续引用、optout/clear并发失败保持屏蔽、供应商超时不拖慢IM、源URL真实、Docker重启记忆仍在、数据目录及.env不进入Git。本文没有任何已通过的运行验收记录。
