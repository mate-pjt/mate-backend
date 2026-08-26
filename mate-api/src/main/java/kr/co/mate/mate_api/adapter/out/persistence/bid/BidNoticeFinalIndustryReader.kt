package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeIndustryReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/** 마지막 정상 수집에서 공식 게시된 최종 업종만 공개·관리자 화면 공통 결과로 읽는다. */
@Component
class BidNoticeFinalIndustryReader(
    private val dsl: DSLContext,
) {
    /** 요청한 공고들을 한 번에 조회하며 공식 무제한 결과나 게시 이력이 없는 공고에는 빈 목록을 반환한다. */
    fun findByBidNoticeIds(bidNoticeIds: Collection<Long>): Map<Long, List<BidNoticeIndustryReadModel>> {
        val publications = findPublicationsByBidNoticeIds(bidNoticeIds)
        return bidNoticeIds.associateWith { publications[it]?.items.orEmpty() }
    }

    /** 마지막 정상 업종 게시 결과와 표시 item을 함께 읽는다. */
    fun findPublicationsByBidNoticeIds(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeIndustryPublicationReadModel> {
        if (bidNoticeIds.isEmpty()) return emptyMap()
        val rows =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME,
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE,
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_NAME,
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.MAPPED_TO_MASTER,
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.REFERENCE_STATUS,
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.FROM_NOTICE_API,
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.FROM_INDUSTRY_MASTER,
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.DISPLAY_ORDER,
                ).from(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
                .leftJoin(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
                .on(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID.eq(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID))
                .where(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.`in`(bidNoticeIds))
                .orderBy(
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.asc(),
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.DISPLAY_ORDER.asc().nullsLast(),
                ).fetch()
        val rowsByNoticeId =
            rows.groupBy { required(it[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID], "업종 publication 공고 ID가 없습니다.") }
        val publications =
            bidNoticeIds.mapNotNull { bidNoticeId ->
                val publicationRows = rowsByNoticeId[bidNoticeId].orEmpty()
                if (publicationRows.isEmpty()) return@mapNotNull null
                val outcome =
                    parseOutcome(
                        required(publicationRows.first()[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME], "업종 publication outcome이 없습니다."),
                    )
                val items =
                    publicationRows.mapNotNull { row ->
                        row[BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_NAME]?.let { industryName ->
                            BidNoticeIndustryReadModel(
                                code = row[BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE],
                                name = industryName,
                                mappedToMaster =
                                    required(
                                        row[BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.MAPPED_TO_MASTER],
                                        "업종 매핑 여부가 없습니다.",
                                    ),
                                referenceStatus =
                                    parseReferenceStatus(
                                        required(row[BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.REFERENCE_STATUS], "업종 참조 상태가 없습니다."),
                                    ),
                                sources =
                                    buildSet {
                                        if (row[BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.FROM_NOTICE_API] ==
                                            true
                                        ) {
                                            add(BidNoticeIndustrySource.NOTICE_API)
                                        }
                                        if (row[BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.FROM_INDUSTRY_MASTER] ==
                                            true
                                        ) {
                                            add(BidNoticeIndustrySource.INDUSTRY_MASTER)
                                        }
                                    },
                            )
                        }
                    }
                when (outcome) {
                    BidNoticeEnrichmentStatus.HAS_ROWS -> {
                        require(items.isNotEmpty()) { "HAS_ROWS 업종 publication에 current industry가 없습니다. bidNoticeId=$bidNoticeId" }
                    }
                    BidNoticeEnrichmentStatus.NO_ROWS -> {
                        require(items.isEmpty()) { "NO_ROWS 업종 publication에 current industry가 존재합니다. bidNoticeId=$bidNoticeId" }
                    }
                    else -> persistenceError("공식 업종 publication은 성공 outcome만 가질 수 있습니다. outcome=$outcome")
                }
                bidNoticeId to BidNoticeIndustryPublicationReadModel(outcome, items)
            }
        return publications.toMap()
    }

    private fun parseOutcome(value: String): BidNoticeEnrichmentStatus =
        runCatching { BidNoticeEnrichmentStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 업종 publication outcome입니다. outcome=$value") }

    private fun parseReferenceStatus(value: String): BidNoticeIndustryReferenceStatus =
        runCatching { BidNoticeIndustryReferenceStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 업종 참조 상태입니다. status=$value") }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

data class BidNoticeIndustryPublicationReadModel(
    val outcome: BidNoticeEnrichmentStatus,
    val items: List<BidNoticeIndustryReadModel>,
)
