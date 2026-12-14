package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.GetMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailSettingPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.SaveMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class MatchedBidEmailSettingPersistenceAdapterTest {
    @Autowired private lateinit var getSetting: GetMatchedBidEmailSettingUseCase

    @Autowired private lateinit var changeSetting: ChangeMatchedBidEmailSettingUseCase

    @Autowired private lateinit var port: MatchedBidEmailSettingPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactions: TransactionTemplate

    @Test
    fun `실제 transaction과 jOOQ는 없는 OFF와 같은 선택의 저장 이력을 보존한다`() {
        val id = account()
        assertThat(getSetting.get(id).enabled).isFalse()
        assertThat(changeSetting.change(ChangeMatchedBidEmailSettingCommand(id, false)).enabled).isFalse()
        assertThat(port.findByAccountId(id)).isNull()
        val enabled = changeSetting.change(ChangeMatchedBidEmailSettingCommand(id, true))
        assertThat(enabled.enabled).isTrue()
        assertThat(enabled.changedAt).isNotNull()
        assertThat(getSetting.get(id)).isEqualTo(enabled)
        val first = requireNotNull(port.findByAccountId(id))
        assertThat(changeSetting.change(ChangeMatchedBidEmailSettingCommand(id, true))).isEqualTo(enabled)
        assertThat(port.findByAccountId(id)).isEqualTo(first)

        // adapter 단독 경로도 같은 값에 대해 시간을 바꾸지 않는지 미래 시각으로 확인한다.
        transactions.executeWithoutResult {
            jdbc.queryForObject("SELECT id FROM accounts WHERE id=? FOR UPDATE", Long::class.java, id)
            port.save(SaveMatchedBidEmailSettingCommand(id, true, first.updatedAt.plusDays(1)))
        }
        assertThat(port.findByAccountId(id)).isEqualTo(first)
        val off = changeSetting.change(ChangeMatchedBidEmailSettingCommand(id, false))
        assertThat(getSetting.get(id)).isEqualTo(off)
        val disabled = requireNotNull(port.findByAccountId(id))
        assertThat(disabled.enabled).isFalse()
        assertThat(off.changedAt).isAtSameInstantAs(disabled.updatedAt)
        assertThat(disabled.createdAt).isEqualTo(first.createdAt)
        changeSetting.change(ChangeMatchedBidEmailSettingCommand(id, false))
        assertThat(port.findByAccountId(id)).isEqualTo(disabled)

        val absentId = account()
        transactions.executeWithoutResult {
            jdbc.queryForObject("SELECT id FROM accounts WHERE id=? FOR UPDATE", Long::class.java, absentId)
            port.save(SaveMatchedBidEmailSettingCommand(absentId, false, OffsetDateTime.parse("2026-09-06T08:30:00+09:00")))
        }
        assertThat(port.findByAccountId(absentId)).isNull()
    }

    @Test
    fun `실제 계정 조회는 비활성과 soft delete를 거부하고 설정을 만들지 않는다`() {
        val id = account()
        jdbc.update("UPDATE accounts SET status='SUSPENDED' WHERE id=?", id)
        assertThat(assertThrows<MateException> { getSetting.get(id) }.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        assertThat(assertThrows<MateException> { changeSetting.change(ChangeMatchedBidEmailSettingCommand(id, true)) }.errorCode)
            .isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        jdbc.update("UPDATE accounts SET deleted_at=CURRENT_TIMESTAMP WHERE id=?", id)
        assertThat(assertThrows<MateException> { getSetting.get(id) }.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_FOUND)
        assertThat(port.findByAccountId(id)).isNull()
    }

    private fun account(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "${UUID.randomUUID()}@example.com",
            ),
        )
}
