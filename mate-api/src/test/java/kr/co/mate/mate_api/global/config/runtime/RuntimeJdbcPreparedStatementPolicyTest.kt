package kr.co.mate.mate_api.global.config.runtime

import com.zaxxer.hikari.HikariDataSource
import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.postgresql.PGConnection
import org.postgresql.jdbc.AutoSave
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import javax.sql.DataSource

@SpringBootTest(properties = ["spring.datasource.hikari.minimum-idle=0", "spring.datasource.hikari.maximum-pool-size=2"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class RuntimeJdbcPreparedStatementPolicyTest {
    @Autowired private lateinit var dataSource: DataSource

    @Test
    fun applicationPool_initialAndReplacementConnectionsKeepFixedPolicy() {
        val pool = dataSource as HikariDataSource
        assertThat(pool.dataSourceProperties.getProperty("autosave")).isEqualTo("conservative")
        assertThat(pool.dataSourceProperties.getProperty("tcpKeepAlive")).isEqualTo("true")
        val firstPid =
            pool.connection.use { first ->
                val pg = first.unwrap(PGConnection::class.java)
                assertThat(pg.autosave).isEqualTo(AutoSave.CONSERVATIVE)
                assertThat(pg.prepareThreshold).isEqualTo(5)
                assertThat(first.autoCommit).isTrue()
                // 답이 없는 DB를 끝없이 기다리지 않는다. 0이면 제한이 없다.
                assertThat(first.networkTimeout).isEqualTo(180_000)
                pool.connection.use { additional ->
                    val other = additional.unwrap(PGConnection::class.java)
                    assertThat(other.backendPID).isNotEqualTo(pg.backendPID)
                    assertThat(other.autosave).isEqualTo(AutoSave.CONSERVATIVE)
                }
                pg.backendPID
            }
        // 이 격리 test pool의 idle 연결만 비워 실제 보충 연결의 생성 속성을 확인한다.
        pool.hikariPoolMXBean.softEvictConnections()
        pool.connection.use { replacement ->
            val pg = replacement.unwrap(PGConnection::class.java)
            assertThat(pg.backendPID).isNotEqualTo(firstPid)
            assertThat(pg.autosave).isEqualTo(AutoSave.CONSERVATIVE)
            assertThat(pg.prepareThreshold).isEqualTo(5)
            assertThat(replacement.networkTimeout).isEqualTo(180_000)
        }
    }

    @Test
    fun policy_refusesAlreadyStartedPoolAndNeverMutatesItsConnections() {
        val pool = dataSource as HikariDataSource
        pool.connection.use { connection ->
            val pid = connection.unwrap(PGConnection::class.java).backendPID
            assertThatThrownBy { RuntimeJdbcPreparedStatementPolicy().postProcessBeforeInitialization(pool, "dataSource") }
                .isInstanceOf(IllegalStateException::class.java)
                .hasMessage("JDBC 고정 정책은 Hikari pool 시작 전에 적용해야 합니다.")
            assertThat(connection.unwrap(PGConnection::class.java).backendPID).isEqualTo(pid)
            connection.createStatement().use { query ->
                query.executeQuery("SELECT 1").use { rows -> assertThat(rows.next()).isTrue() }
            }
        }
        val other = Any()
        assertThat(RuntimeJdbcPreparedStatementPolicy().postProcessBeforeInitialization(other, "other")).isSameAs(other)
    }
}
