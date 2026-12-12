package kr.co.mate.mate_api.adapter.out.persistence.feedback

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.feedback.FeedbackPersistencePort
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class FeedbackPersistenceAdapterTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var feedback: FeedbackPersistencePort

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

    private fun createAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "${UUID.randomUUID()}@example.com",
            ),
        )
}
