package com.campustrade.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 读写分离路由：只读事务走从库，写事务、无事务、写事务里嵌套的只读调用都走主库 */
class ReadWriteDataSourceConfigTest {

    private final Statement primaryStmt = mock(Statement.class);
    private final Statement replicaStmt = mock(Statement.class);
    private DataSource routing;
    private DataSourceTransactionManager txManager;

    @BeforeEach
    void setUp() throws SQLException {
        routing = new ReadWriteDataSourceConfig().dataSource(dataSource(primaryStmt), dataSource(replicaStmt));
        txManager = new DataSourceTransactionManager(routing);
    }

    private static DataSource dataSource(Statement stmt) throws SQLException {
        Connection con = mock(Connection.class);
        when(con.createStatement()).thenReturn(stmt);
        DataSource ds = mock(DataSource.class);
        when(ds.getConnection()).thenReturn(con);
        return ds;
    }

    /** 执行一条 SQL 时实际拿到的是哪个库的连接 */
    private Statement runSql() {
        try {
            return DataSourceUtils.getConnection(routing).createStatement();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private TransactionTemplate tx(boolean readOnly) {
        TransactionTemplate t = new TransactionTemplate(txManager);
        t.setReadOnly(readOnly);
        return t;
    }

    @Test
    void readOnlyTransactionUsesReplica() {
        Statement used = tx(true).execute(s -> runSql());
        assertThat(used).isSameAs(replicaStmt);
    }

    @Test
    void writeTransactionUsesPrimary() {
        Statement used = tx(false).execute(s -> runSql());
        assertThat(used).isSameAs(primaryStmt);
    }

    @Test
    void queryOutsideTransactionUsesPrimary() {
        assertThat(runSql()).isSameAs(primaryStmt);
    }

    @Test
    void readOnlyCallInsideWriteTransactionStaysOnPrimary() {
        Statement inner = tx(false).execute(s -> {
            runSql(); // 先写
            return tx(true).execute(s2 -> runSql()); // 再读：加入外层事务，必须读到刚写的数据
        });
        assertThat(inner).isSameAs(primaryStmt);
    }
}
