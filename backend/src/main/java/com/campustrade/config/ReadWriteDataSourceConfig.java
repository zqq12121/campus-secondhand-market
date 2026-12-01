package com.campustrade.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;

import javax.sql.DataSource;

/**
 * 读写分离：设置 MYSQL_REPLICA_HOST 后生效；不设时不加载，仍是 Spring Boot 默认的单数据源。
 *
 * <p>路由规则：只读事务（{@code @Transactional(readOnly = true)}）走从库，写事务和不在事务里的查询都走主库。
 * 由 {@link LazyConnectionDataSourceProxy} 实现：事务开始时先不取真实连接，等第一条 SQL 执行时，
 * 按事务设置的 readOnly 标记决定从主库还是从库的连接池取连接。
 * 只读方法被写事务调用时加入外层事务，仍走主库，同一事务里写完再读不会读到从库的旧数据。
 *
 * <p>从库有复制延迟，只给能容忍几秒旧数据的查询加 readOnly（商品列表、搜索、推荐）；
 * 库存、订单、支付以及「写完马上要读」的接口一律走主库。
 */
@Configuration
@ConditionalOnExpression("!'${app.datasource.replica.host:}'.isBlank()")
public class ReadWriteDataSourceConfig {

    @Bean
    public HikariDataSource primaryDataSource(DataSourceProperties props) {
        HikariDataSource ds = props.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        ds.setPoolName("primary");
        return ds;
    }

    /** 账号密码与主库相同；连接设为只读，从库本身也开了 super_read_only */
    @Bean
    public HikariDataSource replicaDataSource(DataSourceProperties props,
                                              @Value("${app.datasource.replica.url}") String url) {
        HikariDataSource ds = props.initializeDataSourceBuilder().type(HikariDataSource.class).url(url).build();
        ds.setPoolName("replica");
        ds.setReadOnly(true);
        return ds;
    }

    @Bean
    @Primary
    public DataSource dataSource(@Qualifier("primaryDataSource") DataSource primary,
                                 @Qualifier("replicaDataSource") DataSource replica) {
        LazyConnectionDataSourceProxy proxy = new LazyConnectionDataSourceProxy(primary);
        proxy.setReadOnlyDataSource(replica);
        return proxy;
    }
}
