package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventRecord
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ALERT_EVENTS
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Component

/** 정정·취소·재공고·결과 공개 사건을 같은 원장에 저장하고, 기존 사건과 변하지 않아야 할 내용이 같은지 확인한다. */
@Component
class BidNoticeAlertEventPersistenceWriter(
    private val dsl: DSLContext,
) {
    /**
     * 사건 식별값 순서로 저장하며, 이미 저장된 사건은 처음 발견한 시각과 전달 완료 시각을 보존한다.
     *
     * @param events 공고, 결과 실행, 발생 시각과 사용자에게 보여줄 내용을 확정한 사건 목록
     * @throws IllegalStateException 같은 사건 식별값이 다른 공고·결과·표시 내용을 가리키거나 정정·취소·재공고의 원문 발생 시각이 다를 때
     */
    fun insert(events: List<BidNoticeAlertEventRecord>) {
        if (events.isEmpty()) return
        val ordered = events.sortedBy { it.deduplicationKey }
        val results =
            dsl
                .batch(
                    ordered.map { event ->
                        dsl
                            .insertInto(BID_NOTICE_ALERT_EVENTS)
                            .set(BID_NOTICE_ALERT_EVENTS.EVENT_TYPE, event.eventType.name)
                            .set(BID_NOTICE_ALERT_EVENTS.FOLLOWED_BID_NOTICE_ID, event.followedBidNoticeId)
                            .set(BID_NOTICE_ALERT_EVENTS.TARGET_BID_NOTICE_ID, event.targetBidNoticeId)
                            .set(BID_NOTICE_ALERT_EVENTS.BID_NOTICE_RESULT_ID, event.bidNoticeResultId)
                            .set(BID_NOTICE_ALERT_EVENTS.DEDUPLICATION_KEY, event.deduplicationKey)
                            .set(BID_NOTICE_ALERT_EVENTS.SOURCE_OCCURRED_AT, event.sourceOccurredAt)
                            .set(BID_NOTICE_ALERT_EVENTS.DETECTED_AT, event.detectedAt)
                            .set(BID_NOTICE_ALERT_EVENTS.TITLE_SNAPSHOT, event.titleSnapshot)
                            .set(BID_NOTICE_ALERT_EVENTS.BODY_SNAPSHOT, event.bodySnapshot)
                            .set(BID_NOTICE_ALERT_EVENTS.ACTION_PATH_SNAPSHOT, event.actionPathSnapshot)
                            .onConflict(BID_NOTICE_ALERT_EVENTS.DEDUPLICATION_KEY)
                            .doNothing()
                    },
                ).execute()
        check(results.all { it == 0 || it == 1 }) { "공고 사건 저장 행 수를 해석할 수 없습니다." }
        val alreadyStored = ordered.zip(results.toList()).filter { (_, count) -> count == 0 }.map { (event) -> event }
        if (alreadyStored.isEmpty()) return
        val existing =
            dsl
                .selectFrom(BID_NOTICE_ALERT_EVENTS)
                .where(BID_NOTICE_ALERT_EVENTS.DEDUPLICATION_KEY.`in`(alreadyStored.map { it.deduplicationKey }))
                .fetchMap(BID_NOTICE_ALERT_EVENTS.DEDUPLICATION_KEY)
        check(alreadyStored.all { event -> existing[event.deduplicationKey]?.matchesInvariant(event) == true }) {
            "같은 공고 사건 식별자가 다른 사건 내용을 가리킵니다."
        }
    }

    /**
     * 결과 공개는 우리 서버의 처리 시각이 재처리마다 달라질 수 있어 최초 저장 시각을 그대로 인정한다.
     * 정정·취소·재공고는 원문 발생 시각까지 같아야 같은 사건이므로 그 시각도 비교하며, 발견·전달 시각은 어느 종류에서도 비교하지 않는다.
     */
    private fun Record.matchesInvariant(event: BidNoticeAlertEventRecord): Boolean {
        val sourceOccurredAtMatches =
            event.eventType == BidNoticeAlertEventType.RESULT_COMPLETED ||
                this[BID_NOTICE_ALERT_EVENTS.SOURCE_OCCURRED_AT]?.isEqual(event.sourceOccurredAt) == true
        return this[BID_NOTICE_ALERT_EVENTS.EVENT_TYPE] == event.eventType.name &&
            this[BID_NOTICE_ALERT_EVENTS.FOLLOWED_BID_NOTICE_ID] == event.followedBidNoticeId &&
            this[BID_NOTICE_ALERT_EVENTS.TARGET_BID_NOTICE_ID] == event.targetBidNoticeId &&
            this[BID_NOTICE_ALERT_EVENTS.BID_NOTICE_RESULT_ID] == event.bidNoticeResultId &&
            sourceOccurredAtMatches &&
            this[BID_NOTICE_ALERT_EVENTS.TITLE_SNAPSHOT] == event.titleSnapshot &&
            this[BID_NOTICE_ALERT_EVENTS.BODY_SNAPSHOT] == event.bodySnapshot &&
            this[BID_NOTICE_ALERT_EVENTS.ACTION_PATH_SNAPSHOT] == event.actionPathSnapshot
    }
}
