package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.account.WithdrawAccountUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoCleanup
import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoCleanupPort
import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoStoragePort
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["mate.withdrawn-photo.worker-enabled=true"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, WithdrawnPhotoCleanupIntegrationTest.Storage::class)
@DirtiesContext
class WithdrawnPhotoCleanupIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    class Storage {
        val deleted = ConcurrentHashMap<Long, CountDownLatch>()

        @Bean
        @Primary
        fun testPhotos() =
            WithdrawnPhotoStoragePort { id ->
                deleted[id]?.countDown()
                true
            }
    }

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var storage: Storage

    @Autowired private lateinit var withdrawal: WithdrawAccountUseCase

    @Autowired private lateinit var requests: WithdrawnPhotoCleanupPort

    @Autowired private lateinit var manager: PlatformTransactionManager

    @Test
    fun `탈퇴 트랜잭션이 커밋된 뒤에만 삭제하고 늦게 끝난 작업이 재검사 예약을 취소하지 못한다`() {
        val owner = account()
        val deleted = CountDownLatch(1)
        storage.deleted[owner.accountId] = deleted
        val initial =
            TransactionTemplate(manager).execute {
                withdrawal.withdraw(owner)
                assertThat(deleted.count).isEqualTo(1)
                val at = requireNotNull(time(owner.accountId))
                WithdrawnPhotoCleanup(owner.accountId, at, at)
            }!!
        assertThat(deleted.await(10, TimeUnit.SECONDS)).isTrue()
        val expected = initial.scheduledAt.plusMinutes(20)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (time(owner.accountId)?.isEqual(expected) != true && System.nanoTime() < deadline) {
            Thread.sleep(20)
        }
        requests.reschedule(initial, null)
        assertThat(time(owner.accountId)).isEqualTo(expected)
    }

    private fun time(id: Long): OffsetDateTime? =
        jdbc.queryForObject("SELECT profile_photo_cleanup_at FROM accounts WHERE id=?", OffsetDateTime::class.java, id)

    private fun account(): AccountPrincipal {
        val session = UUID.randomUUID()
        val id =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO accounts(email,name,status,birth_date,profile_image_url)
                    VALUES (?,'합성 회원','ACTIVE','2001-01-01','https://example.invalid/profile') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "contact-$session@example.invalid",
                ),
            )
        jdbc.update(
            """
            INSERT INTO account_login_sessions
                (id,account_id,client_type,refresh_token_digest,refresh_expires_at,last_refreshed_at,created_at,updated_at)
            VALUES (?,?,'WEB',?,now()+interval '1 day',now(),now(),now())
            """.trimIndent(),
            session,
            id,
            "test-$session",
        )
        return AccountPrincipal(id, session)
    }
}
