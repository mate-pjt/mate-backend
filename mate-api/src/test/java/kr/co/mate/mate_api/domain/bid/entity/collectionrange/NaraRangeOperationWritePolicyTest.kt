package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeOperationWritePolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRunWriteMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class NaraRangeOperationWritePolicyTest {
    private val at = Instant.parse("2026-09-10T00:00:00Z")
    private val binding =
        NaraRangeAttemptBinding(
            3,
            NaraRangeAttemptTargetIdentity(
                1,
                2,
                NaraCollectionCoveragePlan(
                    1,
                    at.minusSeconds(60),
                    at,
                    10,
                    setOf(
                        NaraCollectionCoverageGroup(
                            NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
                            NaraBidNoticeQueryType.REGISTERED_AT,
                        ),
                    ),
                ),
                at.plusSeconds(86400),
                NaraRangeCollectionProfile.LIST_WITH_DETAILS,
            ),
            1,
            "dag",
            "run",
            at,
            NaraRangeAttemptStatus.PREPARED,
            null,
        )

    @Test fun `detail source requires completed list and active own operation`() {
        assertThat(permits()).isTrue()
        assertThat(permits(list = NaraCollectionRunOperationStatus.PENDING)).isFalse()
        assertThat(permits(list = NaraCollectionRunOperationStatus.FAILED)).isFalse()
        assertThat(permits(status = NaraCollectionRunOperationStatus.COMPLETED)).isFalse()
        assertThat(permits(run = NaraCollectionRunStatus.COMPLETED)).isFalse()
    }

    @Test fun `unregistered construction purchase operation is never authorized`() {
        NaraRangeRunWriteMode.entries.forEach { mode ->
            assertThat(permits(operation = NaraCollectionRunOperation.PURCHASE_ITEM, mode = mode)).isFalse()
        }
    }

    @Test fun `duplicate stage end is distinct from source write`() {
        assertThat(
            permits(
                mode = NaraRangeRunWriteMode.OPERATION_END,
                status = NaraCollectionRunOperationStatus.COMPLETED,
                run = NaraCollectionRunStatus.COMPLETED,
            ),
        ).isTrue()
        assertThat(
            permits(
                mode = NaraRangeRunWriteMode.OPERATION_END,
                list = NaraCollectionRunOperationStatus.FAILED,
            ),
        ).isFalse()
    }

    @Test fun `attempt end does not require unfinished list but does not authorize raw write`() {
        assertThat(
            permits(
                mode = NaraRangeRunWriteMode.ATTEMPT_END,
                status = NaraCollectionRunOperationStatus.FAILED,
                list = NaraCollectionRunOperationStatus.COMPLETED,
                run = NaraCollectionRunStatus.PARTIALLY_FAILED,
            ),
        ).isTrue()
        assertThat(
            permits(
                status = NaraCollectionRunOperationStatus.FAILED,
                run = NaraCollectionRunStatus.PARTIALLY_FAILED,
            ),
        ).isFalse()
    }

    @Test fun `legacy list-only retains pending list and rejects detail stage endpoint`() {
        val legacy = binding.copy(targetIdentity = binding.targetIdentity.copy(collectionProfile = NaraRangeCollectionProfile.LIST_ONLY))
        assertThat(permits(value = legacy, operation = NaraCollectionRunOperation.BID_NOTICE_LIST)).isTrue()
        assertThat(permits(value = legacy)).isFalse()
        assertThat(
            permits(
                value = legacy,
                operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                mode = NaraRangeRunWriteMode.OPERATION_END,
            ),
        ).isFalse()
        assertThat(
            permits(
                value = legacy,
                operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                status = NaraCollectionRunOperationStatus.COMPLETED,
            ),
        ).isFalse()
    }

    private fun permits(
        value: NaraRangeAttemptBinding = binding,
        operation: NaraCollectionRunOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
        mode: NaraRangeRunWriteMode = NaraRangeRunWriteMode.SOURCE,
        status: NaraCollectionRunOperationStatus = NaraCollectionRunOperationStatus.PENDING,
        list: NaraCollectionRunOperationStatus = NaraCollectionRunOperationStatus.COMPLETED,
        run: NaraCollectionRunStatus = NaraCollectionRunStatus.RUNNING,
    ) = NaraRangeOperationWritePolicy.permits(value, operation, mode, status, list, run)
}
