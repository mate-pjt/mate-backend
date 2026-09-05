package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.application.port.out.bid.noticeevent.BidNoticeResultAlertEventRecordingPort
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventRecord
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeCompletedResultFact
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 결과와 삭제되지 않은 공고를 함께 확인하고 결과 완료 사건을 공통 원장 저장 수단에 전달한다. */
@Repository
class BidNoticeResultAlertEventRecordingPersistenceAdapter(
    private val dsl: DSLContext,
    private val eventWriter: BidNoticeAlertEventPersistenceWriter,
) : BidNoticeResultAlertEventRecordingPort {
    override fun loadCompletedResults(resultIds: Set<Long>): List<BidNoticeCompletedResultFact> {
        if (resultIds.isEmpty()) return emptyList()
        val noticeIds =
            dsl
                .select(BID_NOTICE_RESULTS.BID_NOTICE_ID)
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.ID.`in`(resultIds))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .fetchSet(BID_NOTICE_RESULTS.BID_NOTICE_ID)
        val noticesById =
            dsl
                .select(BID_NOTICES.ID, BID_NOTICES.NOTICE_NAME)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.`in`(noticeIds))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .orderBy(BID_NOTICES.ID.asc())
                .forUpdate()
                .fetchMap(BID_NOTICES.ID, BID_NOTICES.NOTICE_NAME)
        if (noticesById.keys != noticeIds) return emptyList()

        // 공고를 모두 잠근 뒤 결과 ID 순서로 결과를 잠가 사건 생성과 공개 처리가 항상 같은 순서로 기다리게 한다.
        return dsl
            .select(BID_NOTICE_RESULTS.ID, BID_NOTICE_RESULTS.BID_NOTICE_ID)
            .from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.ID.`in`(resultIds))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_RESULTS.ID.asc())
            .forUpdate()
            .fetch { row ->
                val bidNoticeId = requireNotNull(row[BID_NOTICE_RESULTS.BID_NOTICE_ID]) { "개찰 결과의 공고 ID가 없습니다." }
                BidNoticeCompletedResultFact(
                    resultId = requireNotNull(row[BID_NOTICE_RESULTS.ID]) { "개찰 결과 ID가 없습니다." },
                    bidNoticeId = bidNoticeId,
                    noticeName = requireNotNull(noticesById[bidNoticeId]) { "개찰 결과의 공고명이 없습니다." },
                )
            }
    }

    override fun recordEvents(events: List<BidNoticeAlertEventRecord>) {
        eventWriter.insert(events)
    }
}
