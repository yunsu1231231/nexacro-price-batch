package com.example.price.support;

import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.springframework.stereotype.Component;

import java.sql.Statement;
import java.util.Locale;

/**
 * Counts statements actually sent to JDBC (StatementHandler level, so MyBatis local-cache hits are not counted).
 * Cross-checked in the benchmark against MySQL's global Com_select / Com_update status counters.
 */
@Component
@Intercepts({
        @Signature(type = StatementHandler.class, method = "query", args = {Statement.class, ResultHandler.class}),
        @Signature(type = StatementHandler.class, method = "update", args = {Statement.class})
})
public class SqlCountingInterceptor implements Interceptor {

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        if ("query".equals(invocation.getMethod().getName())) {
            SqlStats.select();
        } else {
            StatementHandler h = (StatementHandler) invocation.getTarget();
            String sql = h.getBoundSql().getSql().stripLeading().toUpperCase(Locale.ROOT);
            if (sql.startsWith("INSERT")) SqlStats.insert(); else SqlStats.update();
        }
        return invocation.proceed();
    }
}
