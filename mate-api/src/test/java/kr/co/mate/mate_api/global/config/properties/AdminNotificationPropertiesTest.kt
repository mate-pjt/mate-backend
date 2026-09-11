package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration

class AdminNotificationPropertiesTest {
    @Test
    fun defaults_approvedLimits_matchExactUnits() {
        val value = AdminNotificationProperties()
        assertThat(value.schedulerEnabled).isTrue()
        assertThat(value.fixedDelay).isEqualTo(Duration.ofSeconds(10))
        assertThat(value.candidateLimit).isEqualTo(50)
        assertThat(value.recipientBatchSize).isEqualTo(200)
        assertThat(value.runBudgetMillis).isEqualTo(20000)
        assertThat(value.transactionTimeoutMillis).isEqualTo(10000)
        assertThat(value.lockTimeoutMillis).isEqualTo(2000)
        assertThat(value.claimLease).isEqualTo(Duration.ofSeconds(60))
        assertThat(value.lockAtLeastFor).isEqualTo(Duration.ofSeconds(1))
        assertThat(value.lockAtMostFor).isEqualTo(Duration.ofMinutes(5))
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0, 51, Int.MAX_VALUE])
    fun candidates_invalidLimit_rejects(value: Int) {
        assertThatThrownBy { AdminNotificationProperties(candidateLimit = value) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0, 201, Int.MAX_VALUE])
    fun recipients_invalidLimit_rejects(value: Int) {
        assertThatThrownBy { AdminNotificationProperties(recipientBatchSize = value) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun durations_equalFinishingBoundary_rejectsLeaseAndLock() {
        assertThatThrownBy {
            AdminNotificationProperties(
                claimLease = Duration.ofSeconds(40),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            AdminNotificationProperties(lockAtMostFor = Duration.ofSeconds(40))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(
            AdminNotificationProperties(claimLease = Duration.ofSeconds(40).plusMillis(1)).claimLease,
        ).isEqualTo(Duration.ofMillis(40001))
        assertThatThrownBy {
            AdminNotificationProperties(lockAtLeastFor = Duration.ofMinutes(5))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { AdminNotificationProperties(fixedDelay = Duration.ZERO) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            AdminNotificationProperties(
                lockAtLeastFor = Duration.ZERO,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun budgets_invalidRelationships_rejects() {
        for (value in listOf(0L, -1L, Int.MAX_VALUE.toLong() + 1)) {
            assertThatThrownBy { AdminNotificationProperties(runBudgetMillis = value) }.isInstanceOf(IllegalArgumentException::class.java)
        }
        assertThatThrownBy {
            AdminNotificationProperties(
                transactionTimeoutMillis = 20001,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { AdminNotificationProperties(lockTimeoutMillis = 10001) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { AdminNotificationProperties(transactionTimeoutMillis = 0) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { AdminNotificationProperties(lockTimeoutMillis = 0) }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
