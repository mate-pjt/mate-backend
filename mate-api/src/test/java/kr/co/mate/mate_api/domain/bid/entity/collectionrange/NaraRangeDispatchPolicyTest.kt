package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchRecord
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchState
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class NaraRangeDispatchPolicyTest {
    private val now = Instant.parse("2026-09-11T00:00:00Z")
    private val ready = NaraRangeDispatchRecord(1, NaraRangeDispatchState.READY, 0, 0, null, now)

    @Test fun `first post does not inherit submission deadline from queue admission`() {
        assertThat(NaraRangeDispatchPolicy.nextAction(ready, now.plusSeconds(86400))).isEqualTo(NaraRangeDispatchAction.POST)
        assertThat(NaraRangeDispatchPolicy.exhausted(ready, now.plusSeconds(86400))).isFalse()
    }

    @Test fun `restart with expired token always reconciles by get`() {
        val pending =
            ready.copy(
                postCount = 1,
                token = UUID.randomUUID(),
                tokenExpiresAt = now,
                action = NaraRangeDispatchAction.POST,
                submissionDeadlineAt = now.plusSeconds(300),
            )
        assertThat(NaraRangeDispatchPolicy.nextAction(pending, now)).isEqualTo(NaraRangeDispatchAction.GET)
        assertThat(NaraRangeDispatchPolicy.nextAction(pending.copy(tokenExpiresAt = now.plusSeconds(1)), now)).isNull()
    }

    @Test fun `last reserved get remains eligible for response until token or fixed deadline ends`() {
        val last =
            ready.copy(
                state = NaraRangeDispatchState.RECONCILING,
                postCount = 3,
                getCount = 6,
                token = UUID.randomUUID(),
                tokenExpiresAt = now.plusSeconds(30),
                submissionDeadlineAt = now.plusSeconds(300),
                action = NaraRangeDispatchAction.GET,
            )
        assertThat(NaraRangeDispatchPolicy.exhausted(last, now)).isFalse()
        assertThat(NaraRangeDispatchPolicy.nextAction(last, now)).isNull()
        assertThat(NaraRangeDispatchPolicy.exhausted(last, now.plusSeconds(30))).isTrue()
        assertThat(NaraRangeDispatchPolicy.exhausted(last.copy(submissionDeadlineAt = now), now)).isTrue()
    }

    @Test fun `post and get budgets close only next required action and confirmed ignores submission deadline`() {
        assertThat(NaraRangeDispatchPolicy.exhausted(ready.copy(postCount = 3), now)).isTrue()
        assertThat(
            NaraRangeDispatchPolicy.exhausted(ready.copy(state = NaraRangeDispatchState.RECONCILING, postCount = 3, getCount = 5), now),
        ).isFalse()
        assertThat(
            NaraRangeDispatchPolicy.nextAction(ready.copy(state = NaraRangeDispatchState.CONFIRMED, submissionDeadlineAt = now), now),
        ).isNull()
        assertThat(
            NaraRangeDispatchPolicy.exhausted(ready.copy(state = NaraRangeDispatchState.CONFIRMED, submissionDeadlineAt = now), now),
        ).isFalse()
    }
}
