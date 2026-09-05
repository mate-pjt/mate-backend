package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.BidNoticeAlertEventRecordingPort
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventCommitCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventRecordingContext
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeEventNoticeFact
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL.falseCondition
import org.jooq.impl.DSL.row
import org.springframework.stereotype.Repository

/** 실제 반영된 공고번호 안에서 이전 공고를 찾고, 이미 기록된 내용과 모순되지 않는 관계와 사건만 저장한다. */
@Repository
class BidNoticeAlertEventRecordingPersistenceAdapter(
    private val dsl: DSLContext,
    private val eventWriter: BidNoticeAlertEventPersistenceWriter,
) : BidNoticeAlertEventRecordingPort {
    /**
     * 관련 공고번호의 처리 순서를 먼저 확보하고, 이미 저장된 공고는 ID가 작은 순서로 잠근다.
     * 이후 공고를 저장한 뒤 최신 값으로 이전 공고를 다시 확인하므로 동시에 들어온 수집끼리 관계를 놓치지 않는다.
     *
     * 아직 저장되지 않은 공고는 행을 잠글 수 없어, 같은 번호를 다루는 작업이 관계 기록을 끝낼 때까지
     * 순서대로 처리되게 한다(PostgreSQL transaction advisory lock).
     */
    override fun prepareForNoticeUpsert(sourceNotices: List<BidNoticeUpsertCommand>) {
        if (sourceNotices.isEmpty()) return
        val sourceKeys = sourceNotices.map { it.key }
        require(sourceKeys.distinct().size == sourceKeys.size) {
            "한 공고 목록 원문 처리 안에 같은 공고 key가 중복되었습니다."
        }

        val sourceNoticeNumbers = sourceNotices.mapTo(mutableSetOf(), BidNoticeUpsertCommand::bidNtceNo)
        lockNoticeNumberGates(sourceNotices)
        prelockExistingRecordingNotices(sourceNotices, sourceKeys.toSet(), sourceNoticeNumbers)
    }

    /** 실제 반영된 공고와 그 공고번호로 새로 연결할 수 있는 재공고를 읽은 뒤, 이전 공고 후보만 추가로 조회한다. */
    override fun loadContext(
        appliedNoticeKeys: Set<BidNoticeSourceKey>,
        appliedNoticeNumbers: Set<String>,
    ): BidNoticeAlertEventRecordingContext {
        if (appliedNoticeKeys.isEmpty()) return BidNoticeAlertEventRecordingContext(emptyList(), emptyList())

        val targetCondition = noticeKeyCondition(appliedNoticeKeys).or(unresolvedCondition(appliedNoticeNumbers))
        val targets = fetchNoticeFacts(targetCondition)
        val candidateNumbers =
            targets
                .asSequence()
                .filter { it.isReannouncement && it.previousBidNoticeId == null }
                .map { it.previousBidNoticeNo ?: it.key.bidNtceNo }
                .toSet()
        val candidates =
            if (candidateNumbers.isEmpty()) {
                emptyList()
            } else {
                fetchNoticeFacts(BID_NOTICES.BID_NTCE_NO.`in`(candidateNumbers))
            }
        return BidNoticeAlertEventRecordingContext(targets, candidates)
    }

    /** 관계와 사건이 가리키는 공고를 ID 오름차순으로 확인하고, 비어 있는 이전 공고와 새로운 사건을 저장한다. */
    override fun commit(recording: BidNoticeAlertEventCommitCommand) {
        if (recording.reannouncementRelations.isEmpty() && recording.events.isEmpty()) return
        val relationTargetIds = recording.reannouncementRelations.map { it.targetBidNoticeId }
        require(relationTargetIds.distinct().size == relationTargetIds.size) {
            "한 공고에 둘 이상의 이전 공고 관계를 기록할 수 없습니다."
        }
        val eventKeys = recording.events.map { it.deduplicationKey }
        require(eventKeys.distinct().size == eventKeys.size) {
            "한 요청에 같은 공고 사건 식별자가 중복되었습니다."
        }

        lockNotices(recording)
        connectReannouncements(recording)
        eventWriter.insert(recording.events)
    }

    /** 아직 저장되지 않은 공고도 같은 번호를 다루는 작업의 관계 기록이 끝날 때까지 순서대로 처리되게 한다. */
    private fun lockNoticeNumberGates(sourceNotices: List<BidNoticeUpsertCommand>) {
        val lockNumbers =
            sourceNotices
                .flatMap { notice -> listOf(notice.bidNtceNo) + listOfNotNull(notice.previousBidNoticeNo) }
                .distinct()
                .sorted()
        lockNumbers.forEach { number ->
            dsl.fetch(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, ?))",
                number,
                NOTICE_EVENT_RECORDING_LOCK_NAMESPACE,
            )
        }
    }

    /**
     * 이후 관계 판단이 사용할 수 있는 기존 공고를 한 번에 모아 ID가 작은 순서로 잠근다.
     *
     * 입력 공고, 그 번호를 기다리던 미해결 재공고, 그리고 입력·저장된 재공고 메타데이터가
     * 가리키는 이전 후보 번호를 모두 포함한다.
     * 이 시점 뒤에는 이전 공고 후보가 될 기존 공고 범위를 늘리지 않고,
     * 현재 작업이 새로 저장한 공고와 여기서 확보한 기존 공고만 사용한다.
     */
    private fun prelockExistingRecordingNotices(
        sourceNotices: List<BidNoticeUpsertCommand>,
        sourceKeys: Set<BidNoticeSourceKey>,
        sourceNoticeNumbers: Set<String>,
    ) {
        val targetNotices = fetchNoticeFacts(noticeKeyCondition(sourceKeys).or(unresolvedCondition(sourceNoticeNumbers)))
        val candidateNumbers = candidateNoticeNumbers(sourceNotices, targetNotices)
        val noticeIds = (targetNotices.map { it.id } + findNoticeIdsByNumbers(candidateNumbers)).distinct().sorted()
        lockExistingActiveNotices(noticeIds)
    }

    /** 원문에서 이전 번호가 빠진 경우에도 저장된 미해결 이력을 보존해 잠글 이전 공고 후보 번호를 모두 만든다. */
    private fun candidateNoticeNumbers(
        sourceNotices: List<BidNoticeUpsertCommand>,
        targetNotices: List<BidNoticeEventNoticeFact>,
    ): Set<String> {
        val sourceCandidateNumbers =
            sourceNotices
                .asSequence()
                .filter { it.isReannouncement }
                .map { it.previousBidNoticeNo ?: it.bidNtceNo }
        val storedCandidateNumbers =
            targetNotices
                .asSequence()
                .filter { it.isReannouncement && it.previousBidNoticeId == null }
                .map { it.previousBidNoticeNo ?: it.key.bidNtceNo }
        return sourceCandidateNumbers.toSet() + storedCandidateNumbers.toSet()
    }

    /** 후보 번호에 해당하는 기존 활성 공고 ID를 찾아 관계 판단 전에 확보할 전체 집합에 보탠다. */
    private fun findNoticeIdsByNumbers(candidateNumbers: Set<String>): List<Long> =
        if (candidateNumbers.isEmpty()) {
            emptyList()
        } else {
            dsl
                .select(BID_NOTICES.ID)
                .from(BID_NOTICES)
                .where(BID_NOTICES.DELETED_AT.isNull)
                .and(BID_NOTICES.BID_NTCE_NO.`in`(candidateNumbers))
                .fetch(BID_NOTICES.ID)
                .filterNotNull()
        }

    /** 관련 작업이 서로 반대 순서로 기다리지 않도록 기존 활성 공고를 ID가 작은 순서로 잠근다. */
    private fun lockExistingActiveNotices(noticeIds: List<Long>) {
        if (noticeIds.isEmpty()) return
        dsl
            .select(BID_NOTICES.ID)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.`in`(noticeIds))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .orderBy(BID_NOTICES.ID.asc())
            .forUpdate()
            .fetch(BID_NOTICES.ID)
    }

    /** 조건에 맞고 삭제되지 않은 공고를 읽어, 이전 공고 선택에 필요한 값만 ID 오름차순으로 돌려준다. */
    private fun fetchNoticeFacts(condition: Condition): List<BidNoticeEventNoticeFact> =
        dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICES.NOTICE_NAME,
                BID_NOTICES.NOTICE_PUBLISHED_AT,
                BID_NOTICES.IS_REANNOUNCEMENT,
                BID_NOTICES.PREVIOUS_BID_NOTICE_NO,
                BID_NOTICES.PREVIOUS_BID_NOTICE_ID,
            ).from(BID_NOTICES)
            .where(BID_NOTICES.DELETED_AT.isNull.and(condition))
            .orderBy(BID_NOTICES.ID.asc())
            .fetch { record ->
                BidNoticeEventNoticeFact(
                    id = required(record[BID_NOTICES.ID], "공고 ID가 없습니다."),
                    key =
                        BidNoticeSourceKey(
                            required(record[BID_NOTICES.BID_NTCE_NO], "공고번호가 없습니다."),
                            required(record[BID_NOTICES.BID_NTCE_ORD], "공고차수가 없습니다."),
                        ),
                    noticeName = required(record[BID_NOTICES.NOTICE_NAME], "공고명이 없습니다."),
                    noticePublishedAt = record[BID_NOTICES.NOTICE_PUBLISHED_AT],
                    isReannouncement = record[BID_NOTICES.IS_REANNOUNCEMENT] == true,
                    previousBidNoticeNo = record[BID_NOTICES.PREVIOUS_BID_NOTICE_NO],
                    previousBidNoticeId = record[BID_NOTICES.PREVIOUS_BID_NOTICE_ID],
                )
            }

    /** 공고번호와 차수가 모두 같은 저장 행만 고르는 조건을 만들고, 빈 입력은 어떤 행도 고르지 않는다. */
    private fun noticeKeyCondition(keys: Set<BidNoticeSourceKey>): Condition =
        if (keys.isEmpty()) {
            falseCondition()
        } else {
            row(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD).`in`(keys.map { row(it.bidNtceNo, it.bidNtceOrd) })
        }

    /** 이번에 실제 반영된 공고번호로만 아직 이전 공고를 찾지 못한 재공고를 다시 확인한다. */
    private fun unresolvedCondition(appliedNoticeNumbers: Set<String>): Condition =
        if (appliedNoticeNumbers.isEmpty()) {
            falseCondition()
        } else {
            BID_NOTICES.IS_REANNOUNCEMENT
                .isTrue
                .and(BID_NOTICES.PREVIOUS_BID_NOTICE_ID.isNull)
                .and(
                    BID_NOTICES.PREVIOUS_BID_NOTICE_NO
                        .`in`(appliedNoticeNumbers)
                        .or(
                            BID_NOTICES.PREVIOUS_BID_NOTICE_NO
                                .isNull
                                .and(BID_NOTICES.BID_NTCE_NO.`in`(appliedNoticeNumbers)),
                        ),
                )
        }

    /** 관계와 사건이 가리키는 삭제되지 않은 공고를 ID 오름차순으로 확인해 동시 처리 순서를 일정하게 만든다. */
    private fun lockNotices(recording: BidNoticeAlertEventCommitCommand) {
        val ids =
            (
                recording.reannouncementRelations.flatMap { listOf(it.targetBidNoticeId, it.previousBidNoticeId) } +
                    recording.events.flatMap { listOf(it.followedBidNoticeId, it.targetBidNoticeId) }
            ).distinct().sorted()
        val lockedIds =
            dsl
                .select(BID_NOTICES.ID)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.`in`(ids).and(BID_NOTICES.DELETED_AT.isNull))
                .orderBy(BID_NOTICES.ID.asc())
                .forUpdate()
                .fetch(BID_NOTICES.ID)
                .filterNotNull()
        check(lockedIds == ids) { "사건 기록에 필요한 활성 공고를 모두 잠글 수 없습니다." }
    }

    /** 이전 공고가 비어 있을 때만 연결하며, 다른 처리가 먼저 같은 공고를 연결했다면 두 값이 같은지 확인한다. */
    private fun connectReannouncements(recording: BidNoticeAlertEventCommitCommand) {
        val relations = recording.reannouncementRelations.sortedBy { it.targetBidNoticeId }
        if (relations.isEmpty()) return
        val results =
            dsl
                .batch(
                    relations.map { relation ->
                        dsl
                            .update(BID_NOTICES)
                            .set(BID_NOTICES.PREVIOUS_BID_NOTICE_ID, relation.previousBidNoticeId)
                            .where(
                                BID_NOTICES.ID
                                    .eq(relation.targetBidNoticeId)
                                    .and(BID_NOTICES.PREVIOUS_BID_NOTICE_ID.isNull)
                                    .and(BID_NOTICES.DELETED_AT.isNull),
                            )
                    },
                ).execute()
        val conflicts = relations.zip(results.toList()).filter { (_, count) -> count == 0 }.map { (relation) -> relation }
        check(results.all { it == 0 || it == 1 }) { "재공고 관계 갱신 행 수를 해석할 수 없습니다." }
        if (conflicts.isEmpty()) return
        val existing =
            dsl
                .select(BID_NOTICES.ID, BID_NOTICES.PREVIOUS_BID_NOTICE_ID)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.`in`(conflicts.map { it.targetBidNoticeId }))
                .fetchMap(BID_NOTICES.ID, BID_NOTICES.PREVIOUS_BID_NOTICE_ID)
        check(conflicts.all { existing[it.targetBidNoticeId] == it.previousBidNoticeId }) {
            "이미 연결된 재공고가 다른 이전 공고를 가리킵니다."
        }
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: error(message)

    private companion object {
        private const val NOTICE_EVENT_RECORDING_LOCK_NAMESPACE = 174L
    }
}
