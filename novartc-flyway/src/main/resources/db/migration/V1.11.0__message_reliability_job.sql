-- 全部执行节点升级后由运维在调度平台启用，保留已手动配置的任务。
INSERT INTO job_info (id, job_name, target_service, invoke_class, invoke_method, invoke_params,
                      schedule_type, cron_expression, concurrent_allowed, status, remark)
SELECT REPLACE(UUID(), '-', ''), '消息可靠性巡检', 'novartc-server',
       'io.github.xiaotang.novartc.server.task.MessageReliabilityTask', 'execute', '[]',
       'CRON', '0 * * * * ?', 0, 0, '统计分发和客户端可靠性指标，通知异常与恢复'
WHERE NOT EXISTS (SELECT 1 FROM job_info WHERE target_service = 'novartc-server'
                  AND invoke_class = 'io.github.xiaotang.novartc.server.task.MessageReliabilityTask'
                  AND invoke_method = 'execute' AND is_deleted = 0);
