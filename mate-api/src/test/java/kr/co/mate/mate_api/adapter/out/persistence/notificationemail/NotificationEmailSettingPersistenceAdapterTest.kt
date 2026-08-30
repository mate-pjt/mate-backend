package kr.co.mate.mate_api.adapter.out.persistence.notificationemail

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingPort
import kr.co.mate.mate_api.application.port.out.notificationemail.UpsertNotificationEmailSettingCommand
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NotificationEmailSettingPersistenceAdapterTest {
    @Autowired
    private lateinit var port: NotificationEmailSettingPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts CASCADE")
    }

    @AfterEach
    fun tearDown() {
        jdbc.execute("TRUNCATE TABLE accounts CASCADE")
    }

    @Test
    fun `upsert는 최초 createdAt과 인증 대체 이메일을 보존하며 수신처만 전환한다`() {
        val accountId = insertAccount()
        val created =
            port.upsert(
                UpsertNotificationEmailSettingCommand(
                    accountId,
                    ALTERNATE_EMAIL,
                    NotificationEmailRecipientType.ALTERNATE_EMAIL,
                    CREATED_AT,
                ),
            )

        val changed =
            port.upsert(
                UpsertNotificationEmailSettingCommand(
                    accountId,
                    alternateEmail = null,
                    recipientType = NotificationEmailRecipientType.SIGNUP_EMAIL,
                    now = UPDATED_AT,
                ),
            )

        assertThat(created.createdAt).isEqualTo(CREATED_AT)
        assertThat(changed.accountId).isEqualTo(accountId)
        assertThat(changed.createdAt).isEqualTo(CREATED_AT)
        assertThat(changed.updatedAt).isEqualTo(UPDATED_AT)
        assertThat(changed.alternateEmail).isEqualTo(ALTERNATE_EMAIL)
        assertThat(changed.recipientType).isEqualTo(NotificationEmailRecipientType.SIGNUP_EMAIL)
        assertThat(port.findByAccountId(accountId)).isEqualTo(changed)
        assertThat(changed.toString())
            .contains(
                "accountId=$accountId",
                "recipientType=${NotificationEmailRecipientType.SIGNUP_EMAIL}",
                "createdAt=$CREATED_AT",
                "updatedAt=$UPDATED_AT",
            ).doesNotContain(ALTERNATE_EMAIL.value)
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, status) VALUES ('signup@example.com', 'ACTIVE') RETURNING id",
                Long::class.java,
            ),
        )

    private companion object {
        val ALTERNATE_EMAIL: Email = Email.of("alternate@example.com")
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-30T14:00:00+09:00")
        val UPDATED_AT: OffsetDateTime = CREATED_AT.plusMinutes(1)
    }
}
