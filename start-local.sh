#!/usr/bin/env bash
# 用 JVM 系统属性覆盖端口（优先级高于 jar 内配置和 Nacos 配置），不改源码
# 隔离端口：MySQL 13306 / Redis 16379 / Nacos 18848

COMMON_OPTS="-Dspring.cloud.nacos.discovery.server-addr=127.0.0.1:18848 \
-Dspring.cloud.nacos.config.server-addr=127.0.0.1:18848 \
-Dspring.datasource.url=jdbc:mysql://127.0.0.1:13306/mall?useUnicode=true\&characterEncoding=utf-8\&serverTimezone=Asia/Shanghai\&useSSL=false \
-Dspring.datasource.username=root \
-Dspring.datasource.password=root \
-Dspring.data.redis.host=127.0.0.1 \
-Dspring.data.redis.port=16379"

echo "Starting mall-admin (port 8080) ..."
nohup java $COMMON_OPTS -jar mall-admin/target/mall-admin-1.0-SNAPSHOT.jar > logs/admin.log 2>&1 &
echo $! > logs/admin.pid

echo "Starting mall-gateway (port 8201) ..."
nohup java $COMMON_OPTS -jar mall-gateway/target/mall-gateway-1.0-SNAPSHOT.jar > logs/gateway.log 2>&1 &
echo $! > logs/gateway.pid

echo "Started. Logs in ./logs/"
