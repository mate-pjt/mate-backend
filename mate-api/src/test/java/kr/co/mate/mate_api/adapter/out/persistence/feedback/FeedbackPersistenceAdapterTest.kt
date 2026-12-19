package kr.co.mate.mate_api.adapter.out.persistence.feedback

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.feedback.FeedbackPersistencePort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class FeedbackPersistenceAdapterTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var feedback: FeedbackPersistencePort

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @Test
    fun `같은 계정과 키의 재시도는 첫 본문을 보존하고 다른 계정과 분리한다`() {
        val key = UUID.randomUUID()
        val first = createAccount()
        val second = createAccount()

        assertThat(feedback.save(first, key, "첫 의견")).isTrue()
        assertThat(feedback.save(first, key, "첫 의견")).isTrue()
        assertThat(feedback.save(first, key, "다른 의견")).isFalse()
        assertThat(feedback.save(second, key, "다른 계정 의견")).isTrue()

        val messages =
            jdbc.queryForList(
                "SELECT message FROM feedback_submissions WHERE request_id=? AND created_at IS NOT NULL ORDER BY account_id",
                String::class.java,
                key,
            )
        assertThat(messages).containsExactly("첫 의견", "다른 계정 의견")
    }

    @ParameterizedTest
    @ValueSource(strings = ["첫 의견", "다른 의견"])
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `동시에 같은 키로 보내면 최초 접수 확정 후 본문이 같은 요청만 성공한다`(retry: String) {
        val key = UUID.randomUUID()
        val account = createAccount()
        val transaction = TransactionTemplate(transactionManager)
        Executors.newSingleThreadExecutor().use { executor ->
            val second =
                transaction.execute {
                    assertThat(feedback.save(account, key, "첫 의견")).isTrue()
                    val firstPid = jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)
                    val waiting =
                        executor.submit<Boolean> {
                            requireNotNull(transaction.execute { feedback.save(account, key, retry) })
                        }
                    // 두 번째 트랜잭션이 실제로 첫 접수를 기다리는 것을 확인한 뒤에만 커밋한다.
                    await()
                        .pollInSameThread()
                        .atMost(10, TimeUnit.SECONDS)
                        .until {
                            jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                                Boolean::class.java,
                                firstPid,
                            ) == true
                        }
                    waiting
                }
            assertThat(requireNotNull(second).get(10, TimeUnit.SECONDS)).isEqualTo(retry == "첫 의견")
        }
        val messages = jdbc.queryForList("SELECT message FROM feedback_submissions WHERE request_id=?", String::class.java, key)
        assertThat(messages).containsExactly("첫 의견")
    }

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun `저장 실패 로그에는 오류 분류만 남기고 키와 본문을 제외한다`(output: CapturedOutput) {
        val key = UUID.randomUUID()
        val message = "로그에 남기지 않을 합성 의견"
        val error = assertThrows<MateException> { feedback.save(Long.MAX_VALUE, key, message) }
        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(output.all)
            .contains("SQLSTATE=23503")
            .doesNotContain(key.toString(), message, Long.MAX_VALUE.toString())
    }

    private fun createAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "${UUID.randomUUID()}@example.com",
            ),
        )
}
