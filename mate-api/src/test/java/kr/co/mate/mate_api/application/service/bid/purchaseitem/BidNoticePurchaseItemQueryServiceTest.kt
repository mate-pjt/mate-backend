package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQuery
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSpecificationType
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemQueryPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSectionReadQuery
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.time.OffsetDateTime
import java.util.stream.Stream

class BidNoticePurchaseItemQueryServiceTest {
    @Test
    @DisplayName("선택 분류와 page는 persistence의 count, summary, item 공통 범위로 전달된다")
    fun get_selectedClassification_forwardsExactReadQuery() {
        var captured: BidNoticePurchaseItemSectionReadQuery? = null
        val service =
            service(
                queryPort { query ->
                    captured = query
                    emptySection()
                },
            )

        val result = service.get(BidNoticePurchaseItemQuery(1L, page = 2, size = 25, bidClsfcNo = "10"))

        assertThat(captured).isEqualTo(BidNoticePurchaseItemSectionReadQuery(1L, BidType.GOODS, "10", 2, 25))
        assertThat(result.items).isEmpty()
        assertThat(result.totalElements).isZero()
        assertThat(result.totalPages).isZero()
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("specifications")
    @DisplayName("규격 원문은 문서 종류와 참조 표현이 모두 있을 때만 DOCUMENT_REFERENCE다")
    fun get_specification_preservesSourceAndClassifies(
        specification: String?,
        expected: BidNoticePurchaseItemSpecificationType,
    ) {
        val service = service(queryPort { sectionWithItem(specification) })

        val item = service.get(BidNoticePurchaseItemQuery(1L, 0, 20, "10")).items.single()

        assertThat(item.specification).isEqualTo(specification)
        assertThat(item.specificationType).isEqualTo(expected)
    }

    @Test
    @DisplayName("미공개 공고는 구매품목 section을 읽기 전에 C003으로 거부한다")
    fun get_unpublished_rejectsBeforeSectionRead() {
        var sectionQueried = false
        val service =
            service(
                port =
                    queryPort {
                        sectionQueried = true
                        emptySection()
                    },
                published = false,
            )

        assertThatThrownBy { service.get(BidNoticePurchaseItemQuery(1L, 0, 20, "10")) }
            .isInstanceOfSatisfying(kr.co.mate.mate_api.global.exception.MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(kr.co.mate.mate_api.global.exception.GlobalErrorCode.RESOURCE_NOT_FOUND)
            }
        assertThat(sectionQueried).isFalse()
    }

    private fun service(
        port: BidNoticePurchaseItemQueryPort,
        published: Boolean = true,
    ): BidNoticePurchaseItemQueryService {
        val catalogPort =
            BidNoticeClassificationCatalogQueryPort {
                BidNoticeClassificationCatalogReadModel(
                    1L,
                    BidType.GOODS,
                    listOf(BidNoticeClassificationCatalogReadModel.Item("10", AT)),
                )
            }
        return BidNoticePurchaseItemQueryService(
            BidNoticeClassificationSelectionResolver(
                catalogPort,
                BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { published }),
            ),
            port,
        )
    }

    private fun queryPort(find: (BidNoticePurchaseItemSectionReadQuery) -> BidNoticePurchaseItemSectionReadModel?) =
        object : BidNoticePurchaseItemQueryPort {
            override fun find(query: BidNoticePurchaseItemSectionReadQuery): BidNoticePurchaseItemSectionReadModel? = find(query)
        }

    private fun emptySection(items: List<BidNoticePurchaseItemSectionReadModel.Item> = emptyList()) =
        BidNoticePurchaseItemSectionReadModel(
            bidNoticeId = 1L,
            businessType = BidType.GOODS,
            status = if (items.isEmpty()) BidNoticeEnrichmentStatus.NO_ROWS else BidNoticeEnrichmentStatus.HAS_ROWS,
            collectionFacts = BidNoticeSectionCollectionFacts(requestExists = false),
            sourceVersionAt = AT,
            lastSuccessfulCollectedAt = AT,
            summary =
                BidNoticePurchaseItemSectionReadModel.Summary(
                    itemCount = items.size.toLong(),
                    totalQuantity = null,
                    totalAmount = null,
                    quantityValueCount = 0,
                    unitPriceValueCount = 0,
                    minUnitPrice = null,
                    maxUnitPrice = null,
                ),
            items = items,
            totalElements = items.size.toLong(),
        )

    private fun sectionWithItem(specification: String?) =
        emptySection(
            listOf(
                BidNoticePurchaseItemSectionReadModel.Item(
                    bidClsfcNo = "10",
                    productSequenceNo = 1,
                    itemClassificationNo = null,
                    itemClassificationName = null,
                    detailedItemNo = null,
                    detailedItemName = null,
                    specification = specification,
                    quantity = null,
                    unit = null,
                    unitPrice = null,
                    deliveryDeadline = null,
                    deliveryDays = null,
                    deliveryPlace = null,
                    deliveryCondition = null,
                ),
            ),
        )

    companion object {
        @JvmStatic
        fun specifications(): Stream<Arguments> =
            Stream.of(
                Arguments.of(null, BidNoticePurchaseItemSpecificationType.SOURCE_NOT_PROVIDED),
                Arguments.of("   ", BidNoticePurchaseItemSpecificationType.SOURCE_NOT_PROVIDED),
                Arguments.of("규격서 기준", BidNoticePurchaseItemSpecificationType.INLINE_TEXT),
                Arguments.of("첨부 내용을 반영한 제품", BidNoticePurchaseItemSpecificationType.INLINE_TEXT),
                Arguments.of("제 안 요 청 서 를 확인", BidNoticePurchaseItemSpecificationType.DOCUMENT_REFERENCE),
                Arguments.of("사양서 별첨", BidNoticePurchaseItemSpecificationType.DOCUMENT_REFERENCE),
            )

        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-18T10:00:00+09:00")
    }
}
