package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderActor
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRuleUseCase
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.CreateBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.DeleteBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.UpdateBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderUnit
import kr.co.mate.mate_api.global.exception.BidDeadlineReminderErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional

@SpringBootTest(properties = ["mate.bid-deadline-reminder.scheduler-enabled=false"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidDeadlineReminderRulePersistenceAdapterTest {
    @Autowired
    private lateinit var rules: BidDeadlineReminderRuleUseCase

    private val actor = BidDeadlineReminderActor("rule-persistence-test", null)

    @Test
    fun `Spring translated PostgreSQL active interval conflict remains BDR003`() {
        rules.create(CreateBidDeadlineReminderRuleCommand(17, BidDeadlineReminderUnit.HOUR, actor))
        assertThatThrownBy {
            rules.create(CreateBidDeadlineReminderRuleCommand(1020, BidDeadlineReminderUnit.MINUTE, actor))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(BidDeadlineReminderErrorCode.DUPLICATE_INTERVAL)
        }
    }

    @Test
    fun `database round trip preserves no op display changes and repeated deletion`() {
        val original = rules.create(CreateBidDeadlineReminderRuleCommand(17, BidDeadlineReminderUnit.HOUR, actor))
        val unchanged = rules.update(UpdateBidDeadlineReminderRuleCommand(original.id, 17, BidDeadlineReminderUnit.HOUR, 1, actor))
        assertThat(unchanged).isEqualTo(original)
        val display = rules.update(UpdateBidDeadlineReminderRuleCommand(original.id, 1020, BidDeadlineReminderUnit.MINUTE, 1, actor))
        assertThat(display.effectiveFrom).isEqualTo(original.effectiveFrom)
        assertThat(display.revision).isEqualTo(2)
        rules.delete(DeleteBidDeadlineReminderRuleCommand(original.id, 2, actor))
        rules.delete(DeleteBidDeadlineReminderRuleCommand(original.id, 1, actor))
        assertThat(rules.list().map { it.id }).doesNotContain(original.id)
    }
}
