package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaim
import kr.co.mate.mate_api.global.config.properties.AdminNotificationProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

class ProcessAdminNotificationsServiceTest {
    private val claims = mock(AdminNotificationClaimService::class.java)
    private val delivery = mock(AdminNotificationDeliveryService::class.java)

    @Test
    fun processDue_firstBatchRotatesBeforeLargeDispatchNextBatch() {
        val order = mutableListOf<Long>()
        val count = mutableMapOf<Long, Int>()
        `when`(claims.candidates(anyLong())).thenReturn(listOf(1, 2, 3))
        doAnswer { invocation ->
            val id = invocation.getArgument<Long>(0)
            order.add(id)
            val attempt = count.merge(id, 1, Int::plus)!!
            claim(id, if (attempt <= if (id == 1L) 2 else 1) listOf(id) else emptyList())
        }.`when`(claims).claim(anyLong(), anyLong())
        doAnswer { invocation ->
            invocation
                .getArgument<AdminNotificationClaim>(0)
                .accountIds.size
                .toLong()
        }.`when`(delivery).deliver(anyClaim())
        val result = ProcessAdminNotificationsService(claims, delivery, AdminNotificationProperties()).processDue()
        assertThat(order).containsExactly(1, 2, 3, 1, 2, 3, 1)
        assertThat(result.deliveredRecipients).isEqualTo(4)
        assertThat(result.failedBatches).isZero()
    }

    @Test
    fun processDue_claimCommitUncertaintyAndFailureOfC_doNotRepeatOrStarveNextCandidate() {
        val second = claim(2)
        val third = claim(3)
        `when`(claims.candidates(anyLong())).thenReturn(listOf(1, 2, 3))
        `when`(claims.claim(org.mockito.ArgumentMatchers.eq(1L), anyLong())).thenThrow(IllegalStateException("synthetic-claim-commit"))
        `when`(claims.claim(org.mockito.ArgumentMatchers.eq(2L), anyLong())).thenReturn(second)
        `when`(claims.claim(org.mockito.ArgumentMatchers.eq(3L), anyLong())).thenReturn(third, claim(3, emptyList()))
        `when`(delivery.deliver(second)).thenThrow(IllegalStateException("synthetic-B"))
        `when`(delivery.fail(second)).thenThrow(IllegalStateException("synthetic-C"))
        `when`(delivery.deliver(third)).thenReturn(1)
        val result = ProcessAdminNotificationsService(claims, delivery, AdminNotificationProperties()).processDue()
        assertThat(result.failedBatches).isEqualTo(3)
        assertThat(result.deliveredRecipients).isEqualTo(1)
        verify(claims, times(1)).claim(org.mockito.ArgumentMatchers.eq(1L), anyLong())
        verify(claims, times(1)).claim(org.mockito.ArgumentMatchers.eq(2L), anyLong())
        verify(delivery).fail(second)
    }

    @Test
    fun processDue_budgetSpentDuringRecovery_doesNotClaim() {
        `when`(claims.candidates(anyLong())).thenReturn(listOf(1, 2))
        doAnswer {
            spendTwoHundredMillis()
            0L
        }.`when`(claims).expire(anyLong(), anyLong())
        ProcessAdminNotificationsService(claims, delivery, tinyBudget()).processDue()
        verify(claims, org.mockito.Mockito.never()).claim(anyLong(), anyLong())
        verifyNoInteractions(delivery)
    }

    @Test
    fun processDue_budgetSpentDuringClaim_finishesOwnedBatchButNeverClaimsAgain() {
        `when`(claims.candidates(anyLong())).thenReturn(listOf(1, 2))
        val owned = claim(1)
        doAnswer {
            spendTwoHundredMillis()
            owned
        }.`when`(claims).claim(anyLong(), anyLong())
        `when`(delivery.deliver(owned)).thenReturn(1)
        val result = ProcessAdminNotificationsService(claims, delivery, tinyBudget()).processDue()
        assertThat(result.deliveredRecipients).isEqualTo(1)
        verify(delivery).deliver(owned)
        verify(claims, times(1)).claim(anyLong(), anyLong())
    }

    @Test
    fun processDue_candidateFailure_returnsFailureWithoutDelivery() {
        `when`(claims.candidates(anyLong())).thenThrow(IllegalStateException("synthetic-candidates"))
        val result = ProcessAdminNotificationsService(claims, delivery, AdminNotificationProperties()).processDue()
        assertThat(result.failedBatches).isEqualTo(1)
        assertThat(result.deliveredRecipients).isZero()
        verifyNoInteractions(delivery)
    }

    private fun spendTwoHundredMillis() {
        val started = System.nanoTime()
        val duration = TimeUnit.MILLISECONDS.toNanos(200)
        // park는 조기 반환할 수 있다. 단조 시계로 실제 예산 소진을 확인한다.
        while (System.nanoTime() - started < duration) {
            LockSupport.parkNanos(duration - (System.nanoTime() - started))
        }
        assertThat(System.nanoTime() - started).isGreaterThanOrEqualTo(duration)
    }

    private fun tinyBudget() = AdminNotificationProperties(runBudgetMillis = 100, transactionTimeoutMillis = 1, lockTimeoutMillis = 1)

    private fun claim(
        id: Long,
        accounts: List<Long> = listOf(id),
    ) = AdminNotificationClaim(id, UUID.randomUUID(), accounts)

    private fun anyClaim(): AdminNotificationClaim = any(AdminNotificationClaim::class.java) ?: claim(1)
}
