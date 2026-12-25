-- 开发种子 R__init_data 会重置 admin_menu；对已存在的权限不做修改。
INSERT INTO admin_menu (id, menu_code, menu_name, menu_type, sort_no, visible) VALUES
    ('a1000000000000000000000000000081', 'social:case:view', '动态工单列表', 'BUTTON', 81, 0),
    ('a1000000000000000000000000000082', 'social:case:evidence', '动态工单查证', 'BUTTON', 82, 0),
    ('a1000000000000000000000000000083', 'social:case:handle', '动态工单处置', 'BUTTON', 83, 0),
    ('a1000000000000000000000000000084', 'social:case:restrict', '动态禁发管理', 'BUTTON', 84, 0)
ON DUPLICATE KEY UPDATE menu_code = admin_menu.menu_code;
