package kr.co.mate.mate_api.adapter.input.postgres.notification

import kr.co.mate.mate_api.global.config.properties.AccountNotificationRealtimeProperties
import kr.co.mate.mate_api.global.config.runtime.DATABASE_SOCKET_TIMEOUT_SECONDS
import org.postgresql.ds.PGSimpleDataSource
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails
import org.springframework.stereotype.Component
import java.sql.Connection
import java.time.Duration

/** 일반 요청 connection pool과 분리된 PostgreSQL listener 전용 physical connection을 공급한다. */
interface AccountNotificationPostgresConnectionFactory {
    /** 연결 시도가 반환되거나 실패해야 하는 최대 시간이다. */
    val acquisitionTimeout: Duration

    /**
     * 공유 pool을 점유하지 않는 새 PostgreSQL connection을 연다.
     *
     * @return LISTEN session 수명 동안 호출자가 독점하고 닫아야 하는 connection
     * @throws java.sql.SQLException 제한시간 안에 연결할 수 없거나 JDBC 연결이 실패할 때
     */
    fun open(): Connection
}

/**
 * Boot가 확정한 DB 접속 정보로 bounded pgjdbc connection을 직접 생성한다.
 *
 * @param connectionDetails 현재 profile에서 확정된 JDBC URL과 credential
 * @param properties 연결 시도의 전체 상한
 */
@Component
class PgJdbcAccountNotificationPostgresConnectionFactory(
    connectionDetails: JdbcConnectionDetails,
    properties: AccountNotificationRealtimeProperties,
) : AccountNotificationPostgresConnectionFactory {
    override val acquisitionTimeout: Duration = properties.connectTimeout

    private val dataSource =
        PGSimpleDataSource().apply {
            setURL(connectionDetails.jdbcUrl)
            user = connectionDetails.username
            password = connectionDetails.password
            connectTimeout = acquisitionTimeout.seconds.toInt()
            loginTimeout = acquisitionTimeout.seconds.toInt()
            // 끊긴 연결에서 알림을 끝없이 기다리지 않는다. 주소를 넣은 뒤에 정해야 주소의 같은 옵션보다 앞선다.
            tcpKeepAlive = true
            socketTimeout = DATABASE_SOCKET_TIMEOUT_SECONDS
        }

    /** 설정된 connect·login timeout 안에서 listener 전용 physical connection을 연다. */
    override fun open(): Connection = dataSource.connection
}
