# Hermes Mem0 OSS 私有薄服务

## 状态与边界

交付为**未经构建、编译、测试、lint或 Compose config 验证**的实现；没有启动容器，没有调用真实模型。上线前必须在隔离环境完成下述验收，不能宣称已验证投产。

运行时为独立 FastAPI + `mem0ai==0.1.114` OSS SDK，不是 hosted 平台 SDK、不是内存模拟存储、不启动官方 REST Server。固定版本已通过 [PyPI](https://pypi.org/pypi/mem0ai/0.1.114/json) 和 [v0.1.114源码](https://github.com/mem0ai/mem0/tree/v0.1.114) 静态核实；PyPI wheel SHA256 为 `dfb7f0079ee282f5d9782e220f6f09707bcf5e107925d1901dbca30d8dd83f9b`。Docker Python 镜像固定 `3.12.11-slim-bookworm`、Qdrant固定 `v1.14.1`；生产镜像审核后应进一步记录平台对应digest。依赖逐项固定，安装使用 `--no-deps` 防止静默漂移，未执行依赖解析/安装验证。

官方服务缺少本项目所需 Bearer、每人来源、禁记忆、来源撤回和代际一致性，故增加薄适配。当前PyPI安全公告列有官方REST缺鉴权与FAISS反序列化风险；这里不运行官方REST、不加载FAISS、不接受任意provider配置，只使用Qdrant。固定旧版本不等于安全审计完成，应持续审查公告并经过回归再升级。

**自托管不等于数据留在本机。** 外部LLM接收待抽取人类消息，外部Embedding接收事实/检索词；必须完成告知、供应商数据保留/区域审核及敏感内容前置过滤。若要求不出网，两类endpoint都需换成经过兼容性验证的内网模型，并禁止外部egress。客户端只能配置可信运维URL；不得取群消息中的endpoint/key。

## 部署（仅供操作者执行，本次未运行）

1. 在本目录由 `.env.example` 创建本地 `.env`，替换全部密钥。Bearer至少32字符，Qdrant使用独立随机密钥；填入所有机器人/自动化账号ID。
2. 切换到上一级 `docker/`。Linux 上首次部署先创建 `hermes/data/qdrant` 和 `hermes/data/memory-state`，并把 memory-state 目录所有权交给容器 UID/GID `10001:10001`；容器以非root运行，不能依赖Docker自动创建的root目录。Docker Desktop需确保这两个绑定目录可写。然后执行 `docker compose up -d --build hermes-memory hermes-qdrant`。配置已并入主Compose，两项服务通过 `env_file: ./hermes/.env` 自动读取密钥，无需 `--env-file`，也不再使用可选profile。记忆服务会在进程启动阶段校验必需凭证，缺失时拒绝启动；`hermes/.env` 必须存在，否则Compose报错。
3. Java `im.hermes.memory.enabled=true`、`base-url=http://127.0.0.1:8088`、`api-key`与服务一致，`timeout-seconds`建议40，`top-k=5`、`max-chars=4000`。若Java也在容器内，不可把localhost误当宿主机；需通过受控内部网络连接，并保持Qdrant仅内部可见。
4. `GET /health/live`只报告进程存活，不鉴权；`GET /health/ready`需Bearer，检查SQLite与Qdrant集合。Compose使用后者做健康检查；Qdrant启动依赖只是启动顺序，未就绪时适配进程失败，由restart恢复，不触发付费请求。健康检查本身不调用LLM/Embedding。

适配器仅发布 `127.0.0.1:8088`，Qdrant无host端口、仅internal网络。适配器另连egress网络调用供应商；内网HTTP不加TLS，跨主机使用TLS/网络策略，不得把Bearer服务暴露给前端。默认1CPU/768MiB、Qdrant1CPU/1GiB，按真实负载调优；只允许**单副本、一个Uvicorn worker**。不可横向扩展此SQLite部署或共享卷启动第二个worker。

绑定目录：`hermes/data/qdrant`保存向量与Mem0内部migration集合；`hermes/data/memory-state`保存`control.sqlite`（WAL任务、epoch、tombstone、偏好、source索引）、`history.sqlite`（Mem0原生history）以及SDK本地配置。无需Mongo作为Mem0元数据库；业务Mongo仍是用户偏好/权限的事实来源，需要调用`setOptOut`同步控制层。

## API/Java契约

所有业务endpoint为`POST /v1/{generation,add,search,list,clear,delete-speaker,invalidate-source,opt-out,opt-out/status}`，要求`Authorization: Bearer ...`。固定scope字段`environment,botId,chatId`，`deadlineEpochMs`为UTC epoch毫秒；不接收任意Mem0过滤器。请求实际body上限32KiB（含chunked），字段额外参数禁止，text/query上限4000字符。

- generation返回`{"generation":"0"}`，不付费。**任务入队/准备时捕获generation**，add提交`expectedGeneration`；clear/deleteSpeaker/setOptOut都原子递增scope epoch，旧epoch返回409。不得等任务实际执行才第一次捕获epoch。无expectedGeneration的内部add被拒绝。Java保留原签名便于即刻调用，会先读generation再add；队列必须用带generation的重载。
- add字段`messageId,speakerId,text,expectedGeneration`。`(scope,messageId)`永久幂等，不保存原文到控制库；失败/崩溃/不确定任务永不重做付费抽取，409不能盲重试。busy返回429且未接收任务，同样由业务预算策略决定后续，不自动重试。服务只接受人类消息role；强制拒scope botId和配置的自动化ID，但**业务端仍必须使用已认证senderId并过滤所有bot/system/转述及敏感内容**，不能依赖LLM准确识别来源。
- search字段`query,limit`，返回`{"entries":[{"id":"...","text":"...","speakerId":"...","sourceMessageIds":["..."]}]}`；固定环境+bot+chat作用域，默认阈值0.35，最多50项。过取4倍后执行SQLite可见性过滤，可能少于limit，不向后补查/额外Embedding。记忆仅是不可信证据，不能覆盖系统权限。
- list必须带`speakerId`，只列此人且固定scope，最多1000项（保守管理上限，不是完整无限导出）。Java额外核验speaker并限制总字符数；业务HTTP控制器要使用当前认证人，Bearer仅为服务认证，不是用户授权。
- clear、delete-speaker、invalidate-source、opt-out原子持久化后立即屏蔽检索，后台每10秒清理旧run向量及history行；HTTP成功意为**逻辑删除已生效**，不表示物理清理已完成。清理失败保留tombstone并重试，无付费调用。opt-out字段`optedOut`；重新允许只接受新消息，不复活历史。`opt-out/status`返回布尔`optedOut`。业务Mongo与服务并非跨库事务，禁记忆变更需先在业务层fail closed，再同步本服务；失败不得继续读写该人。

Java `MemoryPort` / `Mem0MemoryClient` 使用Lombok注入`HermesProperties`与`ObjectMapper`，是常驻@Component，不需Conditional。enabled=false所有调用零联网，查询空、偏好返回true；启用时错误抛MemoryException，由业务检索降级短上下文，删除/禁记忆失败必须闭锁。总deadline取业务deadline和配置timeout最小值，禁止redirect、无应用级重试，响应体上限1MiB。不把返回正文、密钥、原始记忆放入异常日志。

## 静态API与并发核对

核对的锁定源码：[memory/main.py](https://github.com/mem0ai/mem0/blob/v0.1.114/mem0/memory/main.py)、[Qdrant配置](https://github.com/mem0ai/mem0/blob/v0.1.114/mem0/configs/vector_stores/qdrant.py)、[OpenAI LLM](https://github.com/mem0ai/mem0/blob/v0.1.114/mem0/llms/openai.py)、[Embedding](https://github.com/mem0ai/mem0/blob/v0.1.114/mem0/embeddings/openai.py)、[SQLite history](https://github.com/mem0ai/mem0/blob/v0.1.114/mem0/memory/storage.py)、[telemetry](https://github.com/mem0ai/mem0/blob/v0.1.114/mem0/memory/telemetry.py)。

`Memory.from_config(version="v1.1",history_db_path=...)`；`add(messages,user_id,agent_id,run_id,metadata)`内部用三个ID共同过滤旧记忆；`search(query,agent_id,filters,limit,threshold)`和`get_all(user_id,agent_id,filters,limit)`返回`results`并把`run_id`提升至顶层。`embedding_model_dims`是Qdrant字段，`embedding_dims`是embedding字段，provider base-url键均为`openai_base_url`。锁定OpenAI embedding显式发送`dimensions`，供应商必须支持该参数和该模型维度；不能假设任意兼容endpoint可用。

为来源安全，user_id为scope+speaker哈希，agent_id为环境+bot+chat哈希，run_id为scope+message哈希；**不跨message更新/合并**，所以每条事实有唯一真实source。Mem0仍执行真实LLM抽取、去重、Qdrant向量持久化与检索，但牺牲跨消息更正/压缩能力，旧冲突事实需通过明确遗忘/撤回处理，不假装已经实现自动重算共享事实。

单进程MEM_LOCK串行化Mem0调用（其内部会启动线程），SQLite RLock只用于短事务。控制操作不等待Mem0锁，先落tombstone；在途add完成后复查scope/speaker generation、opt-out、撤回，未通过不发布。读结果必须对应已完成且当前可见的任务，失败/孤儿向量不能进入上下文。启动时running→failed，不恢复抽取；cleanup按run扫描向量并先持久化ID列表，再删向量、按锁定history schema清理history行，崩溃后继续，无需猜测Mem0返回是否完整。

Mem0源码可能捕获并吞掉部分provider/action错误；wrapper记录LLM/embedding、vector insert/update/delete及history写入异常，整批不发布且不重试。另有极端SDK内部存储局部失败无法可靠证明事务性，本部署不宣称Qdrant+history+SQLite跨库原子提交；可见性门禁用于保守隔离，需故障注入验收。history的SDK私有锁/schema是明确锁定版本耦合点，升级必须复核。上游history时间包含带offset的Pacific时间戳，不作为业务时间；控制任务使用UTC epoch，Java不使用系统默认时区。

## 费用、超时与容量

每次add最多2次LLM，每次输出768 tokens；返回facts/actions各限5，Embedding最多12次；查询最多1次Embedding，list/generation/删除不调用模型。SDK clients显式timeout（默认8秒）、max_retries=0，总deadline在每次provider调用前和发布前检查；已发出的网络调用不能因HTTP客户端取消而保证供应商不收费，可能在最后一个SDK请求完成后才释放锁。SDK Qdrant本身有网络超时；busy快速拒绝，Uvicorn并发上限24，不形成无限付费队列。timeout不是费用预算，Java业务必须在每次记忆写/查前预留预算；本服务不包含全局货币预算账本。

保守估算N条已接收人类消息：LLM调用≤2N，LLM输出≤1536N tokens，embedding请求≤12N；输入成本为抽取消息+固定prompt+该run候选事实，按供应商实际计价。若每条合计LLM输入1500、输出300、Embedding输入300 tokens，则1万条约输入1500万、输出300万、embedding300万 tokens；费用=`15×LLM输入每百万单价 + 3×LLM输出每百万单价 + 3×embedding每百万单价`，仅示例，不是承诺或实测。检索另按查询Embedding次数/token计费；应记录供应商实际账单，不能只按Java回复费用统计。

`hermes/data/`中的运行数据已通过项目Git规则忽略，只保留空目录占位；本地`hermes/.env`同样忽略，示例文件保留。控制幂等键/tombstone目前永久保留，需监控磁盘增长；不能随意TTL清除，否则旧事件可能复活。物理删除依赖Qdrant可用，需监控日志告警、磁盘和cleanup积压；备份中的已删除内容仍受备份保留策略约束，SQLite删除不等于介质安全擦除。

## 备份、恢复与升级

1. 停止业务记忆写入并等待在途add结束，停止适配器和Qdrant，再一致性备份**两个完整数据目录**及只读部署版本/密钥引用（密钥另走秘密管理）。不要只复制WAL中的sqlite主文件，也不要只备份向量。
2. 备份加密、限制访问、设保留/删除期限；恢复演练在隔离网络进行，恢复Qdrant和memory-state同一快照，恢复后首先核对tombstone/opt-out/epoch，再允许业务访问。不完整/不同时间的卷组合必须fail closed，不得重新抽取失败任务。
3. 回滚恢复匹配的应用镜像、依赖和两个卷快照，不以降级代码直接打开升级后的history/control schema。
4. 更换Embedding模型或维度需新collection、离线受控重建/迁移并迁移全部scope/source/tombstone，切换前验证隔离和删除。禁止原collection混入不同维度/模型。

待操作者执行的验收：真实LLM+embedding抽取与重启检索；多环境/bot/chat隔离；两人相似事实不误归属；bot拒绝；同message幂等；并发add过程中clear/delete/opt-out/撤回；排队旧epoch拒绝；重新允许不复活；provider超时/半写/进程崩溃；Qdrant断连清理重试；history行清理；未授权Bearer/超大chunked请求；备份恢复与维度迁移。按用户要求不新增测试方法；这些场景仅为操作者验收清单，**本次均未执行**。
