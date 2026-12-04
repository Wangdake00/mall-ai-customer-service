# mall-swarm 本地隔离环境搭建记录

目标：在本机已有 MySQL(3306)/Redis(6379) 之外，起一套**隔离端口**的中间件，避免污染其他项目。

## 端口映射（隔离）

| 组件 | 容器端口 | 本机映射 | 说明 |
|---|---|---|---|
| MySQL 5.7 | 3306 | **13306** | 避开本机 mysqld(3306) |
| Redis 7 | 6379 | **16379** | 避开 agentlab-redis(6379) |
| Nacos 2.2.3 | 8848 | **18848** | 注册+配置中心 |
| Nacos gRPC | 9848 | 9849 | 2.x 客户端长连接 |

## 步骤

### 1. 启动中间件
```bash
docker compose -f docker-compose-local.yml up -d
docker ps | grep mall-
```

### 2. 建库并导入 SQL
```bash
docker exec -i mall-mysql mysql -uroot -proot -e "CREATE DATABASE IF NOT EXISTS mall DEFAULT CHARACTER SET utf8mb4;"
docker exec -i mall-mysql mysql -uroot -proot mall < document/sql/mall.sql
```

### 3. 导入配置到 Nacos
服务通过 `spring.config.import: nacos:xxx-dev.yaml` 读取配置。需把 `config/*/` 下的 dev yaml 导入 Nacos（默认 namespace=public，dataId=文件名，group=DEFAULT_GROUP）。

用 Nacos Open API 逐条导入：
```bash
for f in config/*/*-dev.yaml; do
  name=$(basename "$f")
  curl -X POST "http://127.0.0.1:18848/nacos/v1/cs/configs" \
    -d "dataId=${name}&group=DEFAULT_GROUP&type=yaml" \
    --data-urlencode "content@${f}"
done
```

### 4. 配置连接地址（关键）
项目默认配置写死 localhost:3306/6379/8848，本机隔离端口不同。两种改法：
- **推荐**：启动时用 Spring 环境变量覆盖（不改源码）
  ```
  SPRING_DATASOURCE_URL=jdbc:mysql://127.0.0.1:13306/mall?...
  SPRING_DATA_REDIS_PORT=16379
  SPRING_CLOUD_NACOS_DISCOVERY_SERVER_ADDR=127.0.0.1:18848
  SPRING_CLOUD_NACOS_CONFIG_SERVER_ADDR=127.0.0.1:18848
  ```
- 或直接改各服务 `application-dev.yml` 的端口（简单但污染源码）

### 5. 构建与启动服务
```bash
mvn clean install -DskipTests   # 根pom，一次构建全部模块
# 先起注册中心依赖的服务，再起网关
java -jar mall-admin/target/mall-admin-1.0-SNAPSHOT.jar
java -jar mall-gateway/target/mall-gateway-1.0-SNAPSHOT.jar
```

### 6. 验证
- Nacos 控制台：http://127.0.0.1:18848/nacos （账号 nacos/nacos），服务列表应看到 mall-admin、mall-gateway
- 网关：http://127.0.0.1:8201/mall-admin/admin/login （应返回登录接口响应，非 404）

## 最小验证集
不需要一次起全部 9 个服务。核心链路 = Nacos + MySQL + Redis + mall-admin + mall-gateway，
验证通过后，search/portal/auth 等按需再起（这些额外依赖 ES/Mongo/RabbitMQ）。

## 实测踩坑记录（2026-12-02，全部已解决）

1. **GitHub 网络不通**：本机代理 502、直连超时 → 改用 Gitee 镜像 `gitee.com/macrozheng/mall-swarm` clone 成功。
2. **maven 构建失败**：pom 绑定 docker-maven-plugin 连作者写死的 `192.168.3.101:2375` → 加 `-Ddocker.skip=true` 跳过。
3. **MySQL root 密码**：容器初始化日志有 `Access denied`，但那是在初始化阶段；初始化完成后 root/root 正常可用。
4. **SQL 导入**：Git Bash 的 `docker exec -i ... < file` 管道失效 → 改用 `docker cp` + `MSYS_NO_PATHCONV=1 docker exec sh -c 'mysql < /tmp/mall.sql'`。结果 76 张表。
5. **Nacos gRPC 端口**：2.x 客户端用 HTTP 端口 +1000 推导 gRPC，18848 → 19848（不是 9848）。compose 里映射 `19848:9848` 才对。
6. **Nacos 配置丢失**：容器重建会丢（内嵌 Derby 无持久卷）→ 重建后重新导入 5 个 dev 配置。
7. **测试账号**：文档写的 `macro:123456` 密码不匹配；**正确可用的是 `test:123456`**。

## 最终验证结果（核心链路全绿）
- 容器：mall-mysql(healthy) / mall-redis(up) / mall-nacos(up)
- 服务：mall-admin(8080) + mall-gateway(8201) 均注册到 Nacos 且 healthy
- 登录：`POST /mall-admin/admin/login` body `{"username":"test","password":"123456"}` → `code:200` + JWT token（经网关转发）
- Logstash 连接 4561/4562/4563 的 WARN 是日志收集器未起，不影响核心功能。

## 已知边界
- 只起了核心 5 件（Nacos+MySQL+Redis+admin+gateway）。search/portal/auth 需要额外起 ES/Mongo/RabbitMQ，未验证。
- Java 21 下构建与运行正常（Spring Boot 3.5 兼容）。
