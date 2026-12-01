#!/bin/sh
# MySQL 从库首次初始化时执行（docker-entrypoint-initdb.d）：
#   1. 从主库导出 campus_trade 全量数据导入本库，导出文件里带主库已执行的 GTID 集合（GTID_PURGED）
#   2. 按 GTID 自动定位开始复制：从库只向主库要自己还没有的事务，不用手动找 binlog 位点
#   3. 打开 super_read_only，除复制线程外谁也写不进从库
set -e
if [ -z "${MYSQL_REPL_PASSWORD:-}" ]; then
  echo "[replica] 未设置 MYSQL_REPL_PASSWORD，无法连接主库复制" >&2
  exit 1
fi
SOURCE_HOST=${MYSQL_SOURCE_HOST:-mysql}
# 主从两边的 root 密码都是 MYSQL_PASSWORD
export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"

# 本库初始化时建 root 账号产生了本机的 GTID，GTID_EXECUTED 非空就不能设置 GTID_PURGED，先清掉
mysql -uroot -e "RESET BINARY LOGS AND GTIDS"
mysqldump -h"$SOURCE_HOST" -uroot --databases campus_trade --single-transaction \
  --set-gtid-purged=ON --routines --triggers --events | mysql -uroot
echo "[replica] 已从 ${SOURCE_HOST} 导入全量数据"

mysql -uroot <<SQL
CHANGE REPLICATION SOURCE TO
  SOURCE_HOST='${SOURCE_HOST}', SOURCE_PORT=3306,
  SOURCE_USER='repl', SOURCE_PASSWORD='${MYSQL_REPL_PASSWORD}',
  SOURCE_AUTO_POSITION=1, GET_SOURCE_PUBLIC_KEY=1;
START REPLICA;
SET PERSIST super_read_only = ON;
SQL
echo "[replica] 已开始从 ${SOURCE_HOST} 复制"
