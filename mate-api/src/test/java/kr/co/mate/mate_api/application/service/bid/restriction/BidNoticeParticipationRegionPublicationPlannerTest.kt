package kr.co.mate.mate_api.application.service.bid.restriction

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class BidNoticeParticipationRegionPublicationPlannerTest {
    private val planner = BidNoticeParticipationRegionPublicationPlanner(BidNoticeRestrictionTransitionPolicy())

    @Test
    fun `정상 지역은 semantic identity로 검증하고 안정 순서를 붙이며 stale 공고는 저장 계획에서 제외한다`() {
        val plan =
            planner.plan(
                input(
                    runNoticeIds = setOf(1, 2, 3),
                    itemsByNoticeId =
                        mapOf(
                            1L to
                                listOf(
                                    item(1, rawName = "충청남도", sequence = 10, sourcePayloadId = 12),
                                    item(1, rawName = "서울특별시", sequence = 2, sourcePayloadId = 11),
                                ),
                        ),
                    staleNoticeIds = setOf(3),
                ),
            )

        assertThat(plan.transitions.map(BidNoticeRestrictionTransition::bidNoticeId)).containsExactly(1, 2)
        assertThat(plan.transitions.map(BidNoticeRestrictionTransition::currentAttemptStatus))
            .containsExactly(BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentStatus.NO_ROWS)
        assertThat(plan.itemsByNoticeId.getValue(1).map { it.rawRegionName to it.displayOrder })
            .containsExactly("서울특별시" to 1, "충청남도" to 2)
        assertThat(plan.staleNoticeIds).containsExactly(3)
    }

    @Test
    fun `빈 item key와 map key가 다른 row를 저장 전에 거부한다`() {
        assertThatThrownBy {
            planner.plan(input(runNoticeIds = setOf(1), itemsByNoticeId = mapOf(1L to emptyList())))
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            planner.plan(input(runNoticeIds = setOf(1, 2), itemsByNoticeId = mapOf(1L to listOf(item(2)))))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `동일 semantic identity가 서로 다른 source 사실이면 저장 전에 거부한다`() {
        assertThatThrownBy {
            planner.plan(
                input(
                    runNoticeIds = setOf(1),
                    itemsByNoticeId =
                        mapOf(
                            1L to
                                listOf(
                                    item(1, sourcePayloadId = 10),
                                    item(1, sourcePayloadId = 11),
                                ),
                        ),
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `완전히 같은 semantic fact 중복만 하나로 접고 잘못된 source 참조는 거부한다`() {
        val duplicate = item(1)
        val plan =
            planner.plan(
                input(
                    runNoticeIds = setOf(1),
                    itemsByNoticeId = mapOf(1L to listOf(duplicate, duplicate)),
                ),
            )

        assertThat(plan.itemsByNoticeId.getValue(1)).containsExactly(duplicate.copy(displayOrder = 1))

        listOf(
            duplicate.copy(sourcePayloadId = 0),
            duplicate.copy(regionId = 0),
            duplicate.copy(rawRegionName = " "),
            duplicate.copy(limitSequenceNo = 0),
        ).forEach { invalidItem ->
            assertThatThrownBy {
                planner.plan(input(runNoticeIds = setOf(1), itemsByNoticeId = mapOf(1L to listOf(invalidItem))))
            }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `전체 실패와 UNKNOWN 또는 범위 밖 이전 상태를 함께 전달하면 거부한다`() {
        assertThatThrownBy {
            planner.plan(
                input(
                    runNoticeIds = setOf(1),
                    hasUnidentifiedFailure = true,
                    unknownNoticeIds = setOf(1),
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            planner.plan(
                input(
                    runNoticeIds = setOf(1),
                    errorMessages = mapOf(2L to "범위 밖 오류"),
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            planner.plan(
                input(
                    runNoticeIds = setOf(1),
                    errorMessages = mapOf(1L to " "),
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            planner.plan(
                input(
                    runNoticeIds = setOf(1),
                    publishedStates =
                        mapOf(
                            2L to BidNoticeRestrictionPublishedState(BidNoticeEnrichmentStatus.NO_ROWS, false),
                        ),
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `식별할 수 없는 실패도 모든 실패 공고에 저장할 오류 메시지를 만든다`() {
        val plan =
            planner.plan(
                input(
                    runNoticeIds = setOf(1, 2),
                    hasUnidentifiedFailure = true,
                ),
            )

        assertThat(plan.errorMessages.keys).containsExactlyInAnyOrder(1, 2)
        assertThat(plan.errorMessages.values).allMatch(String::isNotBlank)
    }

    private fun input(
        runNoticeIds: Set<Long>,
        itemsByNoticeId: Map<Long, List<BidNoticeParticipationRegionItem>> = emptyMap(),
        hasUnidentifiedFailure: Boolean = false,
        unknownNoticeIds: Set<Long> = emptySet(),
        publishedStates: Map<Long, BidNoticeRestrictionPublishedState> = emptyMap(),
        errorMessages: Map<Long, String> = emptyMap(),
        staleNoticeIds: Set<Long> = emptySet(),
    ) = BidNoticeParticipationRegionCompletionInput(
        collectionRunId = 100,
        runNoticeIds = runNoticeIds,
        itemsByNoticeId = itemsByNoticeId,
        identifiedFailureNoticeIds = emptySet(),
        hasUnidentifiedFailure = hasUnidentifiedFailure,
        unknownNoticeIds = unknownNoticeIds,
        publishedStates = publishedStates,
        errorMessages = errorMessages,
        staleNoticeIds = staleNoticeIds,
        observations =
            observations(
                runNoticeIds - staleNoticeIds,
                itemsByNoticeId.keys,
                emptySet(),
                hasUnidentifiedFailure,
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
                    BidNoticeRestrictionDiagnosticKey(at, BidNoticeRestrictionObservationKind.FETCHED, id, 100),
                )
            },
            statuses,
        )
    }

    private fun item(
        bidNoticeId: Long,
        rawName: String = "충청남도",
        sequence: Int = 1,
        sourcePayloadId: Long = 10,
    ) = BidNoticeParticipationRegionItem(
        bidNoticeId = bidNoticeId,
        regionId = null,
        sourcePayloadId = sourcePayloadId,
        rawRegionName = rawName,
        normalizedRegionName = rawName,
        mappingStatus = BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT,
        limitSequenceNo = sequence,
    )
}
