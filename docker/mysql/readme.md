### MySQL 8.4 LTS

Compose 直接拉取官方镜像并加载 `conf/my.cnf`，无需本地构建。从 MySQL 8.0 升级前，先备份数据并确认现有账号不依赖默认禁用的 `mysql_native_password`。

仅在需要将配置打包到独立镜像时，在此目录执行：
```bash
docker build -t im-mysql:8.4.13.1 .
```
