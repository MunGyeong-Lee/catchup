package com.moon.catchup.support;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;

/** SQL로 변경한 search_path가 풀에 남아 다른 테스트에 전달되는 것을 차단한다. */
public final class IsolatedDataSource extends HikariDataSource {
    /** 서로 다른 Spring 테스트 컨텍스트가 유휴 연결로 임시 서버의 연결 한도를 소진하지 않게 한다. */
    public IsolatedDataSource() {
        setMinimumIdle(0);
        setIdleTimeout(10000);
    }

    /** 세션 검증 실패 시 연결을 폐기하고 해당 요청도 실패시킨다. */
    @Override
    public Connection getConnection() throws SQLException {
        Connection connection = super.getConnection();
        try {
            IsolatedPostgresDriver.verifySession(connection);
            return connection;
        } catch (SQLException failure) {
            evictConnection(connection);
            connection.close();
            throw failure;
        }
    }
}
