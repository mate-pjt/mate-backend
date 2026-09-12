package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangePlanningSnapshotPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningDecision
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningRejection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningSnapshot
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class NaraRangeCollectionPreviewServiceTest {
    @Test fun `planning rejections map to their exact public application errors`() {
        val mapping =
            mapOf(
                NaraRangePlanningRejection.INVALID_INPUT to NaraRangeCollectionErrorCode.INVALID_INPUT,
                NaraRangePlanningRejection.LIMIT_EXCEEDED to NaraRangeCollectionErrorCode.LIMIT_EXCEEDED,
                NaraRangePlanningRejection.INVALID_HISTORY to NaraRangeCollectionErrorCode.INVALID_HISTORY,
            )
        mapping.forEach { (reason, expected) ->
            assertThat(
                assertThrows<MateException> {
                    NaraRangePlanningDecision.Rejected(reason).requireRangePlan()
                }.errorCode,
            ).isEqualTo(expected)
        }
    }

    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val command =
        NaraRangePreviewCommand(NaraRangeSelection(now.minusSeconds(1800), now, setOf(group)), NaraRangeRequestMode.MISSING_ONLY, 100)
    private var reads = 0
    private val snapshot =
        NaraRangePlanningSnapshotPort {
            _,
            at,
            ->
            reads++
            assertThat(at).isEqualTo(now)
            NaraRangePlanningSnapshot(emptyList(), emptyList(), emptyList())
        }

    private fun service(enabled: Boolean) =
        NaraRangeCollectionPreviewService(snapshot, NaraRangeCollectionProperties(enabled), Clock.fixed(now, ZoneOffset.UTC))

    @Test fun `disabled and unsafe dates reject before database read`() {
        assertThat(
            assertThrows<MateException> { service(false).preview(command) }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.DISABLED)
        assertThat(
            assertThrows<MateException> {
                service(true).preview(command.copy(selection = command.selection.copy(windowStart = Instant.MIN)))
            }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_INPUT)
        assertThat(reads).isZero()
    }

    @Test fun `preview uses supplied server clock and returns only a two minute confirmation plan`() {
        val result = service(true).preview(command)
        assertThat(reads).isOne()
        assertThat(result.previewedAt).isEqualTo(now)
        assertThat(result.expiresAt).isEqualTo(now.plusSeconds(120))
        assertThat(result.plan.summary.selectionFullyScheduled).isTrue()
    }
}
