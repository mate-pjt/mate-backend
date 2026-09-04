package kr.co.mate.mate_api.application.service.bid.relatednotice

import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeQuery
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeRelationType
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogReadModel
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateQuery
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateQueryPort
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateSliceReadModel
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeMatchCriterion
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceFactsPort
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceFactsQuery
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceMatchFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceStateReadModel
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class RelatedBidNoticeQueryServiceTest {
    @Test
    @DisplayName("공사는 최종 publication 업종 코드로 notice-wide target Slice를 조회한다")
    fun construction_finalIndustryCodes_queriesNoticeWideIndustrySlice() {
        val source = fakeSource(BidType.CONSTRUCTION, industries = setOf("DIRECT", "ALLOWED", "SNAPSHOT"))
        val candidates = FakeCandidatePort(candidateSlice(bidClsfcNo = null))
        val service = service(BidType.CONSTRUCTION, source = source, candidates = candidates)

        val result = service.get(RelatedBidNoticeQuery(1L, page = 2, size = 5))

        assertThat(result.relationType).isEqualTo(RelatedBidNoticeRelationType.INDUSTRY)
        assertThat(result.items.single().bidClsfcNo).isNull()
        assertThat(
            result.items
                .single()
                .projectAmount
                ?.longValue(),
        ).isEqualTo(84_700L)
        assertThat(
            result.items
                .single()
                .projectAmountAvailability.name,
        ).isEqualTo("PROVIDED")
        assertThat(candidates.query?.criterion)
            .isEqualTo(RelatedBidNoticeMatchCriterion.Industry(setOf("DIRECT", "ALLOWED", "SNAPSHOT")))
        assertThat(candidates.query?.requestedAt).isEqualTo(NOW)
        assertThat(candidates.query?.page).isEqualTo(2)
        assertThat(candidates.query?.size).isEqualTo(5)
    }

    @Test
    @DisplayName("사업금액은 상세와 같은 추정가격+부가세 정책을 쓰고 입력이 불완전하면 다른 금액으로 대체하지 않는다")
    fun cardAmount_usesDetailProjectAmountPolicyWithoutFallback() {
        val candidates = FakeCandidatePort(candidateSlice(vatAmount = null))

        val item =
            service(BidType.CONSTRUCTION, source = fakeSource(BidType.CONSTRUCTION, industries = setOf("IND")), candidates = candidates)
                .get(RelatedBidNoticeQuery(1L))
                .items
                .single()

        assertThat(item.projectAmount).isNull()
        assertThat(item.projectAmountAvailability.name).isEqualTo("INCOMPLETE_INPUT")
    }

    @Test
    @DisplayName("물품 선택 분류는 일부 품목만 세부품명이 있어도 전체 기준을 세부품명으로 고정한다")
    fun goods_selectedClassification_prefersDetailedItemWithoutMixingFallback() {
        val source =
            fakeSource(
                BidType.GOODS,
                items =
                    listOf(
                        item(detailed = "DETAIL-1", classification = "ITEM-1"),
                        item(detailed = null, classification = "ITEM-2"),
                    ),
            )
        val candidates = FakeCandidatePort(candidateSlice(bidClsfcNo = "2"))
        val service = service(BidType.GOODS, classifications = listOf("2", "10"), source = source, candidates = candidates)

        val result = service.get(RelatedBidNoticeQuery(1L, bidClsfcNo = "10"))

        assertThat(source.factsQuery?.selectedBidClsfcNo).isEqualTo("10")
        assertThat(result.relationType).isEqualTo(RelatedBidNoticeRelationType.DETAILED_ITEM)
        assertThat(candidates.query?.criterion).isEqualTo(RelatedBidNoticeMatchCriterion.DetailedItem(setOf("DETAIL-1")))
    }

    @Test
    @DisplayName("물품 parent scope에 세부품명이 없으면 알려진 모든 분류의 물품분류번호를 사용한다")
    fun goods_parentScope_withoutDetailedItem_usesItemClassification() {
        val source = fakeSource(BidType.GOODS, items = listOf(item(classification = "ITEM-1"), item(classification = "ITEM-2")))
        val candidates = FakeCandidatePort(candidateSlice(bidClsfcNo = "1"))
        val service = service(BidType.GOODS, classifications = listOf("1"), source = source, candidates = candidates)

        val result = service.get(RelatedBidNoticeQuery(1L))

        assertThat(source.factsQuery?.selectedBidClsfcNo).isNull()
        assertThat(result.relationType).isEqualTo(RelatedBidNoticeRelationType.ITEM_CLASSIFICATION)
        assertThat(candidates.query?.criterion)
            .isEqualTo(RelatedBidNoticeMatchCriterion.ItemClassification(setOf("ITEM-1", "ITEM-2")))
    }

    @Test
    @DisplayName("용역은 업종, 세부품명, 물품분류 순으로 첫 non-empty 기준 하나만 사용한다")
    fun service_usesApprovedGlobalFallbackOrder() {
        val cases =
            listOf(
                fakeSource(
                    BidType.SERVICE,
                    industries = setOf("SVC"),
                    items = listOf(item("D", "I")),
                ) to
                    RelatedBidNoticeRelationType.INDUSTRY,
                fakeSource(BidType.SERVICE, items = listOf(item("D", "I"))) to RelatedBidNoticeRelationType.DETAILED_ITEM,
                fakeSource(BidType.SERVICE, items = listOf(item(classification = "I"))) to RelatedBidNoticeRelationType.ITEM_CLASSIFICATION,
            )

        cases.forEach { (source, expected) ->
            val result = service(BidType.SERVICE, source = source).get(RelatedBidNoticeQuery(1L))

            assertThat(result.relationType).isEqualTo(expected)
        }
    }

    @Test
    @DisplayName("공식 업종 코드와 품목 기준이 모두 없으면 wildcard 없이 빈 Slice를 반환한다")
    fun noMatchFacts_returnsEmptyWithoutCandidateQuery() {
        val candidates = FakeCandidatePort(candidateSlice())
        val service = service(BidType.SERVICE, source = fakeSource(BidType.SERVICE), candidates = candidates)

        val result = service.get(RelatedBidNoticeQuery(1L))

        assertThat(result.relationType).isNull()
        assertThat(result.items).isEmpty()
        assertThat(result.hasNext).isFalse()
        assertThat(candidates.query).isNull()
    }

    @Test
    @DisplayName("삭제된 기준 공고는 빈 Slice 대신 C003으로 거부한다")
    fun deletedSource_returnsNotFound() {
        val source = FakeSourceFactsPort(state(BidType.GOODS, deletedAt = NOW.minusMinutes(1)), facts())
        val candidates = FakeCandidatePort(candidateSlice())

        assertThatThrownBy {
            service(BidType.GOODS, source = source, candidates = candidates).get(RelatedBidNoticeQuery(1L))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        }
        assertThat(candidates.query).isNull()
    }

    @Test
    @DisplayName("미공개 기준 공고는 source 상태와 비교 facts보다 먼저 C003으로 거부한다")
    fun unpublishedSource_rejectsBeforeSourceReads() {
        val source = fakeSource(BidType.GOODS, items = listOf(item(classification = "I")))
        val candidates = FakeCandidatePort(candidateSlice())

        assertThatThrownBy {
            service(BidType.GOODS, source = source, candidates = candidates, published = false)
                .get(RelatedBidNoticeQuery(1L))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        }
        assertThat(source.stateQuery).isNull()
        assertThat(source.factsQuery).isNull()
        assertThat(candidates.query).isNull()
    }

    @Test
    @DisplayName("마감·취소된 기준 공고도 공식 식별값으로 진행 중 후보를 조회한다")
    fun endedSource_queriesActiveCandidates() {
        val endedStates =
            listOf(
                state(BidType.GOODS, status = BidNoticeStatus.CANCELLED),
                state(BidType.GOODS, bidEndAt = NOW),
            )

        endedStates.forEach { state ->
            val source = FakeSourceFactsPort(state, facts(items = listOf(item(classification = "I"))))
            val candidates = FakeCandidatePort(candidateSlice())

            val result = service(BidType.GOODS, source = source, candidates = candidates).get(RelatedBidNoticeQuery(1L))

            assertThat(result.relationType).isEqualTo(RelatedBidNoticeRelationType.ITEM_CLASSIFICATION)
            assertThat(result.items).hasSize(1)
            assertThat(candidates.query?.requestedAt).isEqualTo(NOW)
        }
    }

    @Test
    @DisplayName("마감시각이 없으면 active source이며 없는 공고와 overflow paging은 기존 오류로 구분한다")
    fun activeAndInvalidSource_boundariesAreSeparated() {
        val activeSource = fakeSource(BidType.GOODS, items = listOf(item(classification = "I")))
        val activeResult = service(BidType.GOODS, source = activeSource).get(RelatedBidNoticeQuery(1L))
        assertThat(activeResult.relationType).isEqualTo(RelatedBidNoticeRelationType.ITEM_CLASSIFICATION)

        assertThatThrownBy {
            service(BidType.GOODS, source = FakeSourceFactsPort(null, facts())).get(RelatedBidNoticeQuery(404L))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        }
        assertThatThrownBy {
            service(BidType.GOODS, source = activeSource).get(RelatedBidNoticeQuery(1L, page = Int.MAX_VALUE, size = 100))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
    }

    @Test
    @DisplayName("canonical이지만 source가 소유하지 않은 분류는 공통 분류 선택의 404 오류다")
    fun unknownClassification_returnsResourceNotFoundWithoutCandidateQuery() {
        val source = fakeSource(BidType.GOODS, items = listOf(item(classification = "ITEM-1")))
        val candidates = FakeCandidatePort(candidateSlice())
        val service = service(BidType.GOODS, classifications = listOf("1"), source = source, candidates = candidates)

        assertThatThrownBy {
            service.get(RelatedBidNoticeQuery(1L, bidClsfcNo = "99"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        }
        assertThat(source.factsQuery).isNull()
        assertThat(candidates.query).isNull()
    }

    private class FakeSourceFactsPort(
        private val state: RelatedBidNoticeSourceStateReadModel?,
        private val facts: RelatedBidNoticeSourceMatchFactsReadModel,
    ) : RelatedBidNoticeSourceFactsPort {
        var stateQuery: Long? = null
        var factsQuery: RelatedBidNoticeSourceFactsQuery? = null

        override fun findState(bidNoticeId: Long): RelatedBidNoticeSourceStateReadModel? {
            stateQuery = bidNoticeId
            return state
        }

        override fun findMatchFacts(query: RelatedBidNoticeSourceFactsQuery): RelatedBidNoticeSourceMatchFactsReadModel {
            factsQuery = query
            return facts
        }
    }

    private class FakeCandidatePort(
        private val result: RelatedBidNoticeCandidateSliceReadModel = candidateSlice(),
    ) : RelatedBidNoticeCandidateQueryPort {
        var query: RelatedBidNoticeCandidateQuery? = null

        override fun findSlice(query: RelatedBidNoticeCandidateQuery): RelatedBidNoticeCandidateSliceReadModel {
            this.query = query
            return result
        }
    }

    private fun service(
        bidType: BidType,
        classifications: List<String> = emptyList(),
        source: FakeSourceFactsPort = fakeSource(bidType),
        candidates: FakeCandidatePort = FakeCandidatePort(),
        published: Boolean = true,
    ): RelatedBidNoticeQueryService {
        val catalogPort =
            BidNoticeClassificationCatalogQueryPort { bidNoticeId ->
                BidNoticeClassificationCatalogReadModel(
                    bidNoticeId = bidNoticeId,
                    businessType = bidType,
                    items =
                        classifications.mapIndexed { index, value ->
                            BidNoticeClassificationCatalogReadModel.Item(value, NOW.plusMinutes(index.toLong()))
                        },
                )
            }
        return RelatedBidNoticeQueryService(
            BidNoticeClassificationSelectionResolver(
                catalogPort,
                BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { published }),
            ),
            source,
            candidates,
            FIXED_CLOCK,
        )
    }

    private fun fakeSource(
        bidType: BidType,
        industries: Set<String> = emptySet(),
        items: List<RelatedBidNoticeSourceMatchFactsReadModel.PurchaseItem> = emptyList(),
    ) = FakeSourceFactsPort(state(bidType), facts(industries, items))

    private fun state(
        bidType: BidType,
        status: BidNoticeStatus = BidNoticeStatus.NORMAL,
        bidEndAt: OffsetDateTime? = null,
        deletedAt: OffsetDateTime? = null,
    ) = RelatedBidNoticeSourceStateReadModel(1L, bidType, status, bidEndAt, deletedAt)

    private fun facts(
        industries: Set<String> = emptySet(),
        items: List<RelatedBidNoticeSourceMatchFactsReadModel.PurchaseItem> = emptyList(),
    ) = RelatedBidNoticeSourceMatchFactsReadModel(industries, items)

    private fun item(
        detailed: String? = null,
        classification: String? = null,
    ) = RelatedBidNoticeSourceMatchFactsReadModel.PurchaseItem(detailed, classification)

    companion object {
        private val FIXED_CLOCK = Clock.fixed(Instant.parse("2026-08-24T01:00:00Z"), ZoneId.of("Asia/Seoul"))
        private val NOW = OffsetDateTime.now(FIXED_CLOCK)

        private fun candidateSlice(
            bidClsfcNo: String? = null,
            vatAmount: Long? = 7_700L,
        ) = RelatedBidNoticeCandidateSliceReadModel(
            items =
                listOf(
                    RelatedBidNoticeCandidateSliceReadModel.Item(
                        bidNoticeId = 2L,
                        bidClsfcNo = bidClsfcNo,
                        knownClassificationCount = if (bidClsfcNo == null) 0 else 2,
                        noticeName = "관련 공고",
                        bidType = BidType.CONSTRUCTION,
                        participationRegionDisplayName = "경기도",
                        noticePublishedAt = NOW.minusDays(1),
                        estimatedPrice = 77_000L,
                        vatAmount = vatAmount,
                    ),
                ),
            hasNext = true,
        )
    }
}
