-- 初始种子数据
-- 仅创建演示用接入方与只读后台账号；生产环境的真实密钥由运维通过后台创建并轮换。
-- 刻意不内置超级管理员默认密码：v1 在配置里留默认密码，部署时极易被忽略而带着弱口令上线。

INSERT INTO pt_app (app_id, app_name, app_secret, status, contact)
VALUES ('demo', '演示接入方', 'demo-secret-please-rotate-before-production', 'ENABLED', 'dev@example.com')
ON CONFLICT (app_id) DO NOTHING;

INSERT INTO pt_app_config (app_id, config_key, config_value, description)
VALUES ('demo', 'bucket.default-expire-days', '365', '默认有效期（天）'),
       ('demo', 'reversal.expired-bucket-policy', 'REJECT', '冲正时原桶已过期的处理策略'),
       ('demo', 'freeze.default-timeout-minutes', '30', '冻结单默认超时（分钟）')
ON CONFLICT (app_id, config_key) DO NOTHING;
