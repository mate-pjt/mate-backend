package kr.co.mate.mate_api.adapter.out.persistence.bidnoticealert

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeProgressConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationConditionFactory
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertCategoryCountsReadModel
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertItemReadModel
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertManagedListQueryPort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertPageReadModel
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertPageReadQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BID_NOTICE_ALERTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 사용자가 알림을 켠 공개 공고를 선택한 분류로 나누어 조회하고 분류별 공고 수도 함께 계산한다. */
@Repository
class AccountBidNoticeAlertManagedListQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val progressConditions: BidNoticeProgressConditionFactory,
    private val categoryConditions: AccountBidNoticeAlertCategoryConditionFactory,
    private val publicationConditions: BidNoticeUserPublicationConditionFactory,
) : AccountBidNoticeAlertManagedListQueryPort {
    /**
     * 분류별 공고 수와 현재 페이지의 공고를 같은 조회 시점의 데이터로 계산한다.
     *
     * @param query 계정, 분류, 페이지 정보와 공고 상태를 판정할 기준 시각
     * @return 요청 분류의 페이지와 모든 분류의 고유 공고 수
     *
     * 페이지 시작 위치는 큰 정수로 계산해 숫자 범위를 넘지 않게 한다. 시작 위치가 전체 건수보다 크면 건수만 조회해
     * PostgreSQL이 처리할 수 없는 큰 페이지 번호도 빈 목록과 정확한 건수로 반환한다.
     */
    override fun findPage(query: AccountBidNoticeAlertPageReadQuery): AccountBidNoticeAlertPageReadModel {
        val categories = categoryConditions.conditions(query.requestedAt)
        val counts = countByCategory(query.accountId, categories)
        val totalElements = counts.count(query.category)
        val offset = query.page.toLong() * query.size.toLong()
        // 결과 범위를 벗어난 페이지는 시작 위치를 데이터베이스에 전달하지 않고 건수와 빈 목록만 반환한다.
        val content =
            if (offset >= totalElements) {
                emptyList()
            } else {
                findContent(query, requireNotNull(categories[query.category]), offset)
            }
        return AccountBidNoticeAlertPageReadModel(content, totalElements, counts)
    }

    private fun findContent(
        query: AccountBidNoticeAlertPageReadQuery,
        category: Condition,
        offset: Long,
    ): List<AccountBidNoticeAlertItemReadModel> {
        val progressState = progressStateField(query.requestedAt)
        return dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICES.NOTICE_NAME,
                BID_NOTICES.STATUS,
                progressState,
                BID_NOTICES.BID_BEGIN_DATE,
                BID_NOTICES.BID_END_DATE,
                BID_NOTICES.OPEN_DATE,
                ACCOUNT_BID_NOTICE_ALERTS.REGISTERED_AT,
            ).from(ACCOUNT_BID_NOTICE_ALERTS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID))
            .where(activeListCondition(query.accountId))
            .and(category)
            .orderBy(ACCOUNT_BID_NOTICE_ALERTS.REGISTERED_AT.desc(), BID_NOTICES.ID.desc())
            .limit(query.size)
            .offset(offset)
            .fetch { row -> row.toItem(query.category, progressState) }
    }

    /** 네 분류의 공고 수를 한 번에 계산해 전체 합계와 현재 분류의 건수가 같은 시점을 가리키게 한다. */
    private fun countByCategory(
        accountId: Long,
        categories: Map<AccountBidNoticeAlertCategory, Condition>,
    ): AccountBidNoticeAlertCategoryCountsReadModel {
        val total = DSL.countDistinct(BID_NOTICES.ID).`as`("total_count")
        val general = DSL.countDistinct(BID_NOTICES.ID).filterWhere(requireNotNull(categories[AccountBidNoticeAlertCategory.GENERAL]))
        val corrected = DSL.countDistinct(BID_NOTICES.ID).filterWhere(requireNotNull(categories[AccountBidNoticeAlertCategory.CORRECTED]))
        val closed = DSL.countDistinct(BID_NOTICES.ID).filterWhere(requireNotNull(categories[AccountBidNoticeAlertCategory.CLOSED]))
        val resultCompleted =
            DSL.countDistinct(BID_NOTICES.ID).filterWhere(requireNotNull(categories[AccountBidNoticeAlertCategory.RESULT_COMPLETED]))
        val row =
            requireNotNull(
                dsl
                    .select(total, general, corrected, closed, resultCompleted)
                    .from(ACCOUNT_BID_NOTICE_ALERTS)
                    .join(BID_NOTICES)
                    .on(BID_NOTICES.ID.eq(ACCOUNT_BID_NOTICE_ALERTS.BID_NOTICE_ID))
                    .where(activeListCondition(accountId))
                    .fetchOne(),
            )
        return AccountBidNoticeAlertCategoryCountsReadModel(
            total = requireNotNull(row[total]).toLong(),
            general = requireNotNull(row[general]).toLong(),
            corrected = requireNotNull(row[corrected]).toLong(),
            closed = requireNotNull(row[closed]).toLong(),
            resultCompleted = requireNotNull(row[resultCompleted]).toLong(),
        )
    }

    /** 기존 공개 목록과 같은 취소·결과·기간 순서로 사용자 표시 진행 상태를 만든다. */
    private fun progressStateField(requestedAt: OffsetDateTime): Field<String> =
        DSL
            .case_()
            .`when`(progressConditions.condition(BidNoticeProgressState.CANCELLED, requestedAt), BidNoticeProgressState.CANCELLED.name)
            .`when`(
                progressConditions.condition(BidNoticeProgressState.RESULT_AVAILABLE, requestedAt),
                BidNoticeProgressState.RESULT_AVAILABLE.name,
            ).`when`(progressConditions.condition(BidNoticeProgressState.UPCOMING, requestedAt), BidNoticeProgressState.UPCOMING.name)
            .`when`(progressConditions.condition(BidNoticeProgressState.OPEN, requestedAt), BidNoticeProgressState.OPEN.name)
            .otherwise(BidNoticeProgressState.CLOSED.name)
            .`as`("progress_state")

    /** 알림을 끄지 않았고 삭제되지 않았으며 사용자에게 공개된 공고만 목록과 모든 분류별 건수에 포함한다. */
    private fun activeListCondition(accountId: Long) =
        ACCOUNT_BID_NOTICE_ALERTS.ACCOUNT_ID
            .eq(accountId)
            .and(ACCOUNT_BID_NOTICE_ALERTS.DISABLED_AT.isNull)
            .and(BID_NOTICES.DELETED_AT.isNull)
            .and(publicationConditions.existsFor(BID_NOTICES.ID))

    private fun Record.toItem(
        category: AccountBidNoticeAlertCategory,
        progressState: Field<String>,
    ) = AccountBidNoticeAlertItemReadModel(
        bidNoticeId = requireNotNull(this[BID_NOTICES.ID]),
        bidNtceNo = requireNotNull(this[BID_NOTICES.BID_NTCE_NO]),
        bidNtceOrd = requireNotNull(this[BID_NOTICES.BID_NTCE_ORD]),
        noticeName = requireNotNull(this[BID_NOTICES.NOTICE_NAME]),
        status = BidNoticeStatus.valueOf(requireNotNull(this[BID_NOTICES.STATUS])),
        progressState = BidNoticeProgressState.valueOf(requireNotNull(this[progressState])),
        category = category,
        bidBeginAt = this[BID_NOTICES.BID_BEGIN_DATE],
        bidCloseAt = this[BID_NOTICES.BID_END_DATE],
        openAt = this[BID_NOTICES.OPEN_DATE],
        registeredAt = requireNotNull(this[ACCOUNT_BID_NOTICE_ALERTS.REGISTERED_AT]),
    )

    private fun AccountBidNoticeAlertCategoryCountsReadModel.count(category: AccountBidNoticeAlertCategory): Long =
        when (category) {
            AccountBidNoticeAlertCategory.GENERAL -> general
            AccountBidNoticeAlertCategory.CORRECTED -> corrected
            AccountBidNoticeAlertCategory.CLOSED -> closed
            AccountBidNoticeAlertCategory.RESULT_COMPLETED -> resultCompleted
        }
}
