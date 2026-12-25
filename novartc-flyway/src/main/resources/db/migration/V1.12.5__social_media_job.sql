-- 待 novartc-server 全节点部署并完成动态审核表迁移后，在调度平台启用。
INSERT INTO job_info (id, job_name, target_service, invoke_class, invoke_method, invoke_params,
                      schedule_type, cron_expression, concurrent_allowed, status, remark)
SELECT REPLACE(UUID(), '-', ''), '朋友圈图片回收', 'novartc-server',
       'io.github.xiaotang.novartc.server.task.SocialMediaCleanupTask', 'execute', '[]',
       'CRON', '0 0/15 * * * ?', 0, 0, '回收过期临时图片、旧封面和已过保留期的已删动态图片'
WHERE NOT EXISTS (SELECT 1 FROM job_info WHERE target_service = 'novartc-server'
                  AND invoke_class = 'io.github.xiaotang.novartc.server.task.SocialMediaCleanupTask'
                  AND invoke_method = 'execute' AND is_deleted = 0);
