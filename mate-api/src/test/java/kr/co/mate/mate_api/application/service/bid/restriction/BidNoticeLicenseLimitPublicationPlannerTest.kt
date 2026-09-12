package kr.co.mate.mate_api.application.service.bid.restriction

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class BidNoticeLicenseLimitPublicationPlannerTest {
    private val planner =
        BidNoticeLicenseLimitPublicationPlanner(
            BidNoticeRestrictionTransitionPolicy(),
            BidNoticeLicenseLimitFinalIndustryFingerprint(),
        )

    @Test
    @DisplayName("canonical source와 final industry가 있는 공고는 HAS, 나머지 정상 coverage 공고는 NO로 게시한다")
    fun plan_hasAndNo_buildsWholeSetPublication() {
        val plan =
            planner.plan(
                input(
                    runNoticeIds = setOf(2L, 1L),
                    sourcePayloads = mapOf(1L to 11L),
                    industries = mapOf(1L to listOf(industry("code:0037", "0037", "실내건축공사업", 4))),
                ),
            )

        assertThat(plan.transitions.map { it.bidNoticeId to it.currentAttemptStatus })
            .containsExactly(1L to BidNoticeEnrichmentStatus.HAS_ROWS, 2L to BidNoticeEnrichmentStatus.NO_ROWS)
        assertThat(plan.sourcePayloadIdByNoticeId).containsExactlyEntriesOf(mapOf(1L to 11L))
        assertThat(
            plan.industriesByNoticeId
                .getValue(1L)
                .single()
                .displayOrder,
        ).isEqualTo(1)
        assertThat(plan.finalFingerprintByNoticeId.getValue(1L)).hasSize(64)
    }

    @Test
    @DisplayName("실패와 미확정 시도는 이전 HAS와 NO publication을 모두 보존한다")
    fun plan_failureAndUnknown_preservePreviousPublication() {
        val plan =
            planner.plan(
                input(
                    runNoticeIds = setOf(1L, 2L),
                    identifiedFailures = setOf(1L),
                    unknownNoticeIds = setOf(2L),
                    publishedStates =
                        mapOf(
                            1L to BidNoticeRestrictionPublishedState(BidNoticeEnrichmentStatus.HAS_ROWS, true),
                            2L to BidNoticeRestrictionPublishedState(BidNoticeEnrichmentStatus.NO_ROWS, false),
                        ),
                    errors = mapOf(1L to "수집 실패", 2L to "계층 미확정"),
                ),
            )

        assertThat(
            plan.observations.diagnosticsByNoticeId.values
                .map { it.status },
        ).containsExactly(BidNoticeEnrichmentStatus.FETCH_FAILED, BidNoticeEnrichmentStatus.UNKNOWN)
        assertThat(plan.transitions).isEmpty()
        assertThat(plan.sourcePayloadIdByNoticeId).isEmpty()
        assertThat(plan.industriesByNoticeId).isEmpty()
    }

    @Test
    @DisplayName("전역 실패와 정상 final set이 함께 있으면 정상 공고는 HAS_ROWS가 우선한다")
    fun plan_globalFailure_rowsWin() {
        val plan =
            planner.plan(
                input(
                    runNoticeIds = setOf(1L, 2L),
                    sourcePayloads = mapOf(1L to 11L),
                    industries = mapOf(1L to listOf(industry("name:원문 업종", null, "원문 업종", 1))),
                    globalFailure = true,
                ),
            )

        assertThat(plan.transitions.map { it.currentAttemptStatus })
            .containsExactly(BidNoticeEnrichmentStatus.HAS_ROWS)
        assertThat(plan.observations.operationOutcomesByNoticeId.values)
            .containsExactly(BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentStatus.FETCH_FAILED)
    }

    @Test
    @DisplayName("canonical source와 final industry 공고 집합이 다르면 저장 계획을 만들지 않는다")
    fun plan_mismatchedSourceAndFinal_rejects() {
        assertThatThrownBy {
            planner.plan(
                input(
                    runNoticeIds = setOf(1L),
                    sourcePayloads = mapOf(1L to 11L),
                    industries = emptyMap(),
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun input(
        runNoticeIds: Set<Long>,
        sourcePayloads: Map<Long, Long> = emptyMap(),
        industries: Map<Long, List<BidNoticeLicenseLimitFinalIndustry>> = emptyMap(),
        identifiedFailures: Set<Long> = emptySet(),
        globalFailure: Boolean = false,
        unknownNoticeIds: Set<Long> = emptySet(),
        publishedStates: Map<Long, BidNoticeRestrictionPublishedState> = emptyMap(),
        errors: Map<Long, String> = emptyMap(),
    ) = BidNoticeLicenseLimitCompletionInput(
        collectionRunId = 7L,
        runNoticeIds = runNoticeIds,
        sourcePayloadIdByNoticeId = sourcePayloads,
        finalIndustriesByNoticeId = industries,
        identifiedFailureNoticeIds = identifiedFailures,
        hasUnidentifiedFailure = globalFailure,
        unknownNoticeIds = unknownNoticeIds,
        publishedStates = publishedStates,
        errorMessages = errors,
        staleNoticeIds = emptySet(),
        observations =
            observations(
                runNoticeIds,
                industries.keys,
                identifiedFailures,
                globalFailure,
                unknownNoticeIds,
            ),
    )

    private fun observations(
        ids: Set<Long>,
        rows: Set<Long>,
        failures: Set<Long>,
        globalFailure: Boolean,
        unknown: Set<Long>,
    ): BidNoticeRestrictionObservationSelection {
        val at = java.time.Instant.parse("2026-07-07T01:00:00Z")
        val statuses =
            ids.associateWith { id ->
                when {
                    id in rows -> BidNoticeEnrichmentStatus.HAS_ROWS
                    id in failures || globalFailure -> BidNoticeEnrichmentStatus.FETCH_FAILED
                    id in unknown -> BidNoticeEnrichmentStatus.UNKNOWN
                    else -> BidNoticeEnrichmentStatus.NO_ROWS
                }
            }
        return BidNoticeRestrictionObservationSelection(
            statuses
                .filterValues { it == BidNoticeEnrichmentStatus.HAS_ROWS || it == BidNoticeEnrichmentStatus.NO_ROWS }
                .mapValues { (id, status) ->
                    BidNoticeRestrictionSuccessfulObservation(status, BidNoticeRestrictionObservationKey(at, id), setOf(id))
                },
            statuses.mapValues { (id, status) ->
                BidNoticeRestrictionDiagnosticObservation(
                    status,
                    BidNoticeRestrictionDiagnosticKey(at, BidNoticeRestrictionObservationKind.FETCHED, id, 7),
                )
            },
            statuses,
        )
    }

    private fun industry(
        key: String,
        code: String?,
        name: String,
        displayOrder: Int,
    ) = BidNoticeLicenseLimitFinalIndustry(
        industryKey = key,
        industryId = null,
        industryCode = code,
        industryName = name,
        mappedToMaster = false,
        referenceStatus = BidNoticeIndustryReferenceStatus.UNMAPPED,
        sources = setOf(BidNoticeIndustrySource.NOTICE_API),
        displayOrder = displayOrder,
    )
}
