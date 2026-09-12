package kr.co.mate.mate_api.domain.bid.entity.collectioncoverage

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageCheck
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageEvidence
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageMetadata
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageReason
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageStatus
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageVerifier
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class NaraCollectionCoverageVerifierTest {
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val plan =
        NaraCollectionCoveragePlan(1, Instant.parse("2026-09-09T00:00:00Z"), Instant.parse("2026-09-09T00:30:00Z"), 2, setOf(group))
    private val verifier = NaraCollectionCoverageVerifier()

    @Test fun `legacy does not infer proof from processed pages`() {
        assertThat(verifier.verify(null, listOf(page(1, 0))).status).isEqualTo(NaraCollectionCoverageStatus.LEGACY_UNVERIFIED)
    }

    @Test fun `zero result requires successful page one for every planned group`() {
        assertThat(verifier.verify(plan, emptyList()).status).isEqualTo(NaraCollectionCoverageStatus.PENDING)
        assertThat(verifier.verify(plan, listOf(page(1, 0))).status).isEqualTo(NaraCollectionCoverageStatus.VERIFIED)
        val changed = group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
        assertThat(
            verifier.verify(plan.copy(expectedGroups = setOf(group, changed)), listOf(page(1, 0))).reason,
        ).isEqualTo(NaraCollectionCoverageReason.MISSING_GROUP)
    }

    @Test fun `middle page missing stays pending even if received jobs all finished`() {
        val result = verifier.verify(plan, listOf(page(1, 5), page(3, 5)))
        assertThat(result.reason).isEqualTo(NaraCollectionCoverageReason.MISSING_PAGE)
        assertThat(result.queryProof).isEqualTo(NaraCollectionCoverageCheck.PENDING)
        assertThat(result.normalization).isEqualTo(NaraCollectionCoverageCheck.COMPLETE)
    }

    @Test fun `complete pages with pending or partially processed jobs cannot certify storage`() {
        val valid = page(1, 1)
        val pending = verifier.verify(plan, listOf(valid.copy(jobStatus = NaraSourcePayloadJobStatus.PROCESSING, succeededItemCount = 0)))
        assertThat(pending.queryProof).isEqualTo(NaraCollectionCoverageCheck.COMPLETE)
        assertThat(pending.status).isEqualTo(NaraCollectionCoverageStatus.PENDING)
        val failed =
            verifier.verify(
                plan,
                listOf(valid.copy(jobStatus = NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED, failedItemCount = 1, succeededItemCount = 0)),
            )
        assertThat(failed.queryProof).isEqualTo(NaraCollectionCoverageCheck.COMPLETE)
        assertThat(failed.status).isEqualTo(NaraCollectionCoverageStatus.INVALID)
    }

    @Test fun `total drift duplicate pages and cross page identity duplicates are permanent invalidity`() {
        assertThat(verifier.verify(plan, listOf(page(1, 3), page(2, 4))).reason).isEqualTo(NaraCollectionCoverageReason.TOTAL_COUNT_CHANGED)
        assertThat(verifier.verify(plan, listOf(page(1, 3), page(1, 3))).status).isEqualTo(NaraCollectionCoverageStatus.INVALID)
        val second = page(2, 3).let { it.copy(metadata = it.metadata!!.copy(rowIdentities = listOf("1-0"))) }
        assertThat(verifier.verify(plan, listOf(page(1, 3), second)).reason).isEqualTo(NaraCollectionCoverageReason.DUPLICATE_IDENTITY)
    }

    @Test fun `response page window size malformed and impossible totals fail closed`() {
        val original = page(1, 1)
        val metadata = original.metadata!!
        val invalids =
            listOf(
                metadata.copy(responsePage = 2),
                metadata.copy(windowEndExclusive = plan.windowEndExclusive.plusSeconds(60)),
                metadata.copy(requestPageSize = 1),
                metadata.copy(totalCount = Long.MAX_VALUE),
                metadata.copy(totalCount = -1),
                metadata.copy(invalidReason = NaraCollectionCoverageReason.MALFORMED_METADATA),
            )
        invalids.forEach {
            assertThat(verifier.verify(plan, listOf(original.copy(metadata = it))).status).isEqualTo(NaraCollectionCoverageStatus.INVALID)
        }
        assertThat(
            verifier.verify(plan, emptyList(), limitExceeded = true).reason,
        ).isEqualTo(NaraCollectionCoverageReason.PAGE_LIMIT_EXCEEDED)
    }

    @Test fun `same identity in registered and changed groups is legitimate`() {
        val changed = group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
        val first = page(1, 1)
        val second = first.copy(jobId = 2, payloadId = 2, group = changed, metadata = first.metadata!!.copy(group = changed))
        assertThat(
            verifier.verify(plan.copy(expectedGroups = setOf(group, changed)), listOf(first, second)).status,
        ).isEqualTo(NaraCollectionCoverageStatus.VERIFIED)
    }

    @Test fun `plan enforces minute aligned finite interval and supported subset`() {
        assertThatThrownBy { plan.copy(windowStart = plan.windowStart.plusSeconds(1)) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            plan.copy(expectedGroups = setOf(group.copy(queryType = NaraBidNoticeQueryType.BID_NOTICE_NO)))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            plan.copy(windowEndExclusive = plan.windowStart.plusSeconds(32 * 86400))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun page(
        number: Int,
        total: Long,
    ): NaraCollectionCoveragePageEvidence {
        val count = minOf(2L, (total - (number - 1) * 2).coerceAtLeast(0)).toInt()
        val metadata =
            NaraCollectionCoveragePageMetadata(
                group,
                number,
                2,
                plan.windowStart,
                plan.windowEndExclusive,
                number,
                2,
                total,
                List(count) {
                    "$number-$it"
                },
                "a".repeat(64),
                null,
            )
        return NaraCollectionCoveragePageEvidence(
            number.toLong(),
            number.toLong(),
            group,
            number,
            metadata,
            NaraSourcePayloadJobStatus.PROCESSED,
            count,
            count,
            0,
            0,
        )
    }
}
