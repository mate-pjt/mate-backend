package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.MateApiApplication
import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderActor
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRuleUseCase
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.DeleteBidDeadlineReminderRuleCommand
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.jdbc.core.JdbcTemplate

class BidDeadlineReminderRuleRestartTest {
    @Test
    fun application_allRulesDeleted_restartKeepsEmptyPolicyAndHistory() {
        SharedPostgresTestServers.application.createDatabase().use { database ->
            val arguments =
                arrayOf(
                    "--spring.profiles.active=test",
                    "--server.port=0",
                    "--spring.datasource.url=${database.jdbcUrl}",
                    "--spring.datasource.username=${database.username}",
                    "--spring.datasource.password=${database.password}",
                    "--mate.bid-deadline-reminder.scheduler-enabled=false",
                )
            var deletedId = 0L
            SpringApplicationBuilder(MateApiApplication::class.java).run(*arguments).use { context ->
                val rules = context.getBean(BidDeadlineReminderRuleUseCase::class.java)
                val initial = rules.list().single()
                assertThat(initial.value).isEqualTo(3)
                assertThat(initial.offsetMinutes).isEqualTo(4320)
                assertThat(initial.revision).isEqualTo(1)
                deletedId = initial.id
                rules.delete(
                    DeleteBidDeadlineReminderRuleCommand(initial.id, initial.revision, BidDeadlineReminderActor("restart-test", null)),
                )
                assertThat(rules.list()).isEmpty()
            }
            SpringApplicationBuilder(MateApiApplication::class.java).run(*arguments).use { context ->
                assertThat(context.getBean(BidDeadlineReminderRuleUseCase::class.java).list()).isEmpty()
                val jdbc = context.getBean(JdbcTemplate::class.java)
                assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_deadline_reminder_rules", Int::class.java)).isEqualTo(1)
                assertThat(
                    jdbc.queryForObject(
                        "SELECT revision FROM bid_deadline_reminder_rules WHERE id=? AND deleted_at IS NOT NULL",
                        Long::class.java,
                        deletedId,
                    ),
                ).isEqualTo(2)
            }
        }
    }
}
