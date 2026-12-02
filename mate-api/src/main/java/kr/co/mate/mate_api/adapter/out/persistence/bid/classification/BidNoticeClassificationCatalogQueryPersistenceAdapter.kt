package kr.co.mate.mate_api.adapter.out.persistence.bid.classification

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.BID_CLSFC_NO
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.OBSERVED_AT
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 활성 기초금액·구매품목·개찰결과의 분류와 최초 관찰시각을 결합한다. */
@Repository
internal class BidNoticeClassificationCatalogQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val observationRelation: BidNoticeClassificationObservationRelation,
) : BidNoticeClassificationCatalogQueryPort {
    /** 활성 공고를 찾고 물품·용역이면 active projection의 분류 합집합을 조회한다. */
    override fun findByBidNoticeId(bidNoticeId: Long): BidNoticeClassificationCatalogReadModel? {
        val notice = findActiveNotice(bidNoticeId) ?: return null
        val items =
            if (notice.businessType == BidType.CONSTRUCTION) {
                emptyList()
            } else {
                findClassificationItems(bidNoticeId)
            }
        return BidNoticeClassificationCatalogReadModel(notice.bidNoticeId, notice.businessType, items)
    }

    /** soft-delete되지 않은 공고의 ID와 업무 유형만 조회한다. */
    private fun findActiveNotice(bidNoticeId: Long): ActiveNotice? =
        dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.eq(bidNoticeId))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetchOne { row ->
                ActiveNotice(
                    bidNoticeId = required(row[BID_NOTICES.ID], "분류 catalog 공고 ID가 없습니다."),
                    businessType = enumValue(required(row[BID_NOTICES.BID_TYPE], "분류 catalog 업무 유형이 없습니다.")),
                )
            }

    /** 세 active projection을 union하고 canonical 분류별 MIN(created_at)을 최초 observedAt으로 사용한다. */
    private fun findClassificationItems(bidNoticeId: Long): List<BidNoticeClassificationCatalogReadModel.Item> {
        val observations = observationRelation.table(setOf(bidNoticeId))
        val bidClsfcNo = requiredField(observations, BID_CLSFC_NO, String::class.java)
        val observedAt = requiredField(observations, OBSERVED_AT, OffsetDateTime::class.java)
        val firstObservedAt = DSL.min(observedAt)
        return dsl
            .select(bidClsfcNo, firstObservedAt)
            .from(observations)
            .groupBy(bidClsfcNo)
            .fetch { row ->
                val identity = required(row[bidClsfcNo], "분류 catalog 번호가 없습니다.")
                if (!BidNoticeClassificationIdentityPolicy.isCanonical(identity)) {
                    consistencyError("분류 catalog identity가 canonical 형식이 아닙니다. value=$identity")
                }
                BidNoticeClassificationCatalogReadModel.Item(
                    bidClsfcNo = identity,
                    observedAt = required(row[firstObservedAt], "분류 catalog 최초 관찰시각이 없습니다."),
                )
            }
    }

    /** derived table의 필수 field를 타입과 함께 확인한다. */
    private fun <T : Any> requiredField(
        table: Table<out Record>,
        name: String,
        type: Class<T>,
    ): Field<T> = table.field(name, type) ?: consistencyError("분류 catalog query 필드가 없습니다. field=$name")

    /** 저장된 공고 업무 유형을 지원 enum으로 변환한다. */
    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        enumValues<T>().firstOrNull { it.name == value }
            ?: consistencyError("분류 catalog enum 값이 올바르지 않습니다. value=$value")

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: consistencyError(message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class ActiveNotice(
        val bidNoticeId: Long,
        val businessType: BidType,
    )
}
