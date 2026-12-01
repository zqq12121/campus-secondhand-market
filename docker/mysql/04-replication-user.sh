#!/bin/sh
# MySQL 主库首次初始化时执行（docker-entrypoint-initdb.d）：建主从复制账号 repl，
# 供从库（docker compose --profile replica）连主库拉 binlog。未设置 MYSQL_REPL_PASSWORD 时跳过。
set -e
if [ -z "${MYSQL_REPL_PASSWORD:-}" ]; then
  echo "[replication] 未设置 MYSQL_REPL_PASSWORD，跳过"
  exit 0
fi
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE USER IF NOT EXISTS 'repl'@'%' IDENTIFIED BY '${MYSQL_REPL_PASSWORD}';
GRANT REPLICATION SLAVE ON *.* TO 'repl'@'%';
SQL
echo "[replication] 已创建复制账号 repl"
