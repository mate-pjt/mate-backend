package kr.co.mate.mate_api.application.service.bid.noticeevent

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.BidNoticeAlertEventRecordingPort
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventCommitCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventRecord
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeReannouncementRelation
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventRecordingContext
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventType
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeEventNoticeFact
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.math.BigInteger
import java.time.Duration
import java.time.OffsetDateTime

/** 실제 반영된 공고만 정정·취소 사건으로 인정하고, 원문 식별자를 우선해 재공고 관계와 사건을 결정한다. */
@Service
class BidNoticeAlertEventRecordingService(
    private val recordingPort: BidNoticeAlertEventRecordingPort,
    private val dispatchService: BidNoticeAlertEventDispatchService,
) {
    /**
     * 공고 저장 전에 같은 트랜잭션에서 이후 재공고 관계·사건 기록이 확인할 수 있는 기존 공고 범위를 준비한다.
     *
     * 빈 입력은 원문 전체 실패나 성공 항목 0건처럼 사건 판단 대상이 없는 상태이므로
     * 저장 계층에 잠금을 요청하지 않는다.
     *
     * @param sourceNotices 이번 공고 목록 원문에서 검증을 마치고 곧 저장할 모든 공고 값
     * @throws org.springframework.transaction.IllegalTransactionStateException 호출 전에 데이터베이스 트랜잭션이 시작되지 않은 경우
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun prepareForNoticeUpsert(sourceNotices: List<BidNoticeUpsertCommand>) {
        if (sourceNotices.isEmpty()) return
        recordingPort.prepareForNoticeUpsert(sourceNotices)
    }

    /**
     * 실제 저장된 공고만 정정·취소 후보로 제한하고, 그 공고번호로 이전 공고를 찾을 수 있는 재공고까지 함께 기록한다.
     *
     * 명시된 이전 공고번호는 정확히 같은 번호만 허용한다.
     * 번호가 없을 때만 같은 공고번호의 더 작은 숫자 차수를 사용한다.
     * 실제 반영됐다고 전달받은 공고의 원문 값이나 저장된 공고를 찾을 수 없으면 전체 처리를 실패시킨다.
     * 사건을 기록한 공고가 이미 공개됐다면 같은 작업에서 현재 유효한 등록 계정의 알림까지 만든다.
     *
     * @param sourceNotices 이번 원문에서 검증을 마친 공고별 저장 값
     * @param appliedNoticeKeys 저장소가 이번 처리에서 실제 추가하거나 갱신한 공고번호와 차수
     * @param detectedAt 우리 서버가 사건을 처음 받아들인 시각
     * @throws IllegalStateException 실제 반영 공고를 찾을 수 없거나 사건·알림 저장 결과가 예상과 다를 때
     * @throws org.springframework.transaction.IllegalTransactionStateException 호출 전에 데이터베이스 트랜잭션이 시작되지 않은 경우
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun recordAppliedNotices(
        sourceNotices: List<BidNoticeUpsertCommand>,
        appliedNoticeKeys: Set<BidNoticeSourceKey>,
        detectedAt: OffsetDateTime,
    ) {
        if (appliedNoticeKeys.isEmpty()) return

        val sourceNoticesByKey = sourceNotices.associateBy(BidNoticeUpsertCommand::key)
        check(sourceNoticesByKey.keys.containsAll(appliedNoticeKeys)) { "실제 반영 공고의 원문 저장 값을 찾을 수 없습니다." }
        val appliedCommands = appliedNoticeKeys.map { checkNotNull(sourceNoticesByKey[it]) }
        val context = recordingPort.loadContext(appliedNoticeKeys, appliedCommands.map { it.bidNtceNo }.toSet())
        val targetsByKey = context.targetNotices.associateBy(BidNoticeEventNoticeFact::key)
        check(targetsByKey.keys.containsAll(appliedNoticeKeys)) { "실제 반영 공고를 저장소에서 찾을 수 없습니다." }

        val changeEvents = changeEvents(appliedCommands, targetsByKey, detectedAt)
        val reannouncementPlans = reannouncementPlans(context, detectedAt)
        logUnresolvedReannouncements(context, reannouncementPlans)
        val events = changeEvents + reannouncementPlans.map { it.event }
        // 이전 공고 관계와 사건을 먼저 확정해 전달 단계가 완성된 사건만 읽게 한다.
        recordingPort.commit(
            BidNoticeAlertEventCommitCommand(
                reannouncementRelations = reannouncementPlans.map { it.relation },
                events = events,
            ),
        )
        if (events.isNotEmpty()) {
            // 대상 공고가 공개된 경우에만 현재 유효한 등록 계정의 알림을 만들고, 비공개면 사건을 보류한다.
            dispatchService.dispatchPublishedNotices(events.map { it.targetBidNoticeId }.toSet())
        }
    }

    /** 변경 종류와 유효한 변경 시각이 모두 있는 실제 반영 공고만 정정·취소 사건으로 만든다. */
    private fun changeEvents(
        appliedCommands: List<BidNoticeUpsertCommand>,
        targetsByKey: Map<BidNoticeSourceKey, BidNoticeEventNoticeFact>,
        detectedAt: OffsetDateTime,
    ): List<BidNoticeAlertEventRecord> =
        appliedCommands.mapNotNull { command ->
            val changedAt = command.noticeChangedAt ?: return@mapNotNull null
            val type =
                when (command.status) {
                    BidNoticeStatus.MODIFIED -> BidNoticeAlertEventType.CORRECTED
                    BidNoticeStatus.CANCELLED -> BidNoticeAlertEventType.CANCELLED
                    BidNoticeStatus.NORMAL, BidNoticeStatus.REBID -> return@mapNotNull null
                }
            // 변경 시각이 발견 시각보다 늦으면 원장에 저장할 수 없다. 같은 원문을 다시 수집해도 사건이 생기지 않아 제외 근거를 남긴다.
            if (changedAt.isAfter(detectedAt)) {
                AppLog.warn(
                    log,
                    "BID_NOTICE_ALERT_FUTURE_CHANGE_SKIPPED",
                    "noticeKey=${command.bidNtceNo}/${command.bidNtceOrd}, aheadBy=${Duration.between(detectedAt, changedAt)}",
                )
                return@mapNotNull null
            }
            val target = checkNotNull(targetsByKey[command.key])
            event(
                type = type,
                followedId = target.id,
                target = target,
                deduplicationKey = "bid-notice:${type.name.lowercase()}:${target.id}:${changedAt.toInstant()}",
                sourceOccurredAt = changedAt,
                detectedAt = detectedAt,
            )
        }

    /** 이미 연결된 공고는 건너뛰고, 정확한 번호 또는 숫자 차수 규칙으로만 이전 공고를 선택한다. */
    private fun reannouncementPlans(
        context: BidNoticeAlertEventRecordingContext,
        detectedAt: OffsetDateTime,
    ): List<ReannouncementPlan> =
        context.targetNotices
            .asSequence()
            .filter { it.isReannouncement && it.previousBidNoticeId == null }
            .mapNotNull { target ->
                val previous = selectPreviousNotice(target, context.previousNoticeCandidates) ?: return@mapNotNull null
                val publishedAt = target.noticePublishedAt ?: return@mapNotNull null
                ReannouncementPlan(
                    relation = BidNoticeReannouncementRelation(target.id, previous.id),
                    event =
                        event(
                            type = BidNoticeAlertEventType.REANNOUNCED,
                            followedId = previous.id,
                            target = target,
                            deduplicationKey = "bid-notice:reannounced:${previous.id}:${target.id}",
                            sourceOccurredAt = publishedAt,
                            detectedAt = detectedAt,
                        ),
                )
            }.toList()

    /** 이미 연결된 공고를 제외하고 이번 처리에서도 이전 공고를 정하지 못한 식별 key만 한 번 기록한다. */
    private fun logUnresolvedReannouncements(
        context: BidNoticeAlertEventRecordingContext,
        plans: List<ReannouncementPlan>,
    ) {
        val resolvedTargetIds = plans.mapTo(mutableSetOf()) { it.relation.targetBidNoticeId }
        val unresolvedKeys =
            context.targetNotices
                .asSequence()
                .filter { it.isReannouncement && it.previousBidNoticeId == null && it.id !in resolvedTargetIds }
                .map { "${it.key.bidNtceNo}/${it.key.bidNtceOrd}" }
                .distinct()
                .sorted()
                .toList()
        if (unresolvedKeys.isEmpty()) return

        AppLog.info(
            log,
            "BID_NOTICE_REANNOUNCEMENT_UNRESOLVED",
            "count=${unresolvedKeys.size}, noticeKeys=${unresolvedKeys.take(MAX_LOGGED_UNRESOLVED_KEYS)}",
        )
    }

    /**
     * 원문 이전 번호가 있으면 정확히 같은 번호의 후보만, 없으면 같은 번호의 더 작은 숫자 차수만 선택한다.
     * 숫자가 아닌 차수는 제목이나 시각으로 보완하지 않아 잘못된 관계를 만들지 않는다.
     */
    private fun selectPreviousNotice(
        target: BidNoticeEventNoticeFact,
        candidates: List<BidNoticeEventNoticeFact>,
    ): BidNoticeEventNoticeFact? {
        val targetPublishedAt = target.noticePublishedAt ?: return null
        val eligible =
            candidates.mapNotNull { candidate ->
                val publishedAt = candidate.noticePublishedAt ?: return@mapNotNull null
                candidate.takeIf { it.id != target.id && publishedAt < targetPublishedAt }?.let { it to publishedAt }
            }
        val previousNo = target.previousBidNoticeNo
        if (previousNo != null) {
            val exactCandidates =
                eligible
                    .filter { (candidate) -> candidate.key.bidNtceNo == previousNo }
                    .mapNotNull { (candidate, publishedAt) -> candidate.toCandidateOrder(publishedAt) }
            return exactCandidates
                .maxWithOrNull(compareBy<CandidateOrder>({ it.publishedAt }, { it.numericOrder }, { it.fact.id }))
                ?.fact
        }
        val targetOrder = target.key.bidNtceOrd.toNumericOrder() ?: return null
        val priorOrderCandidates =
            eligible
                .filter { (candidate) -> candidate.key.bidNtceNo == target.key.bidNtceNo }
                .mapNotNull { (candidate, publishedAt) -> candidate.toCandidateOrder(publishedAt) }
                .filter { it.numericOrder < targetOrder }
        return priorOrderCandidates
            .maxWithOrNull(compareBy<CandidateOrder>({ it.numericOrder }, { it.publishedAt }, { it.fact.id }))
            ?.fact
    }

    private fun BidNoticeEventNoticeFact.toCandidateOrder(publishedAt: OffsetDateTime): CandidateOrder? =
        key.bidNtceOrd.toNumericOrder()?.let { CandidateOrder(this, publishedAt, it) }

    /** 사건 종류에 맞는 고정 제목과 검증된 공고명·내부 이동 경로를 알림에 저장할 값으로 만든다. */
    private fun event(
        type: BidNoticeAlertEventType,
        followedId: Long,
        target: BidNoticeEventNoticeFact,
        deduplicationKey: String,
        sourceOccurredAt: OffsetDateTime,
        detectedAt: OffsetDateTime,
    ) = BidNoticeAlertEventRecord(
        eventType = type,
        followedBidNoticeId = followedId,
        targetBidNoticeId = target.id,
        deduplicationKey = deduplicationKey,
        sourceOccurredAt = sourceOccurredAt,
        detectedAt = detectedAt,
        titleSnapshot = type.title,
        bodySnapshot = target.noticeName.take(MAX_BODY_LENGTH),
        actionPathSnapshot = "/bid-notices/${target.id}",
    )

    /** 숫자 차수만 관계 비교에 사용하고, 변환할 수 없는 원문 식별자는 추측하지 않는다. */
    private fun String.toNumericOrder(): BigInteger? = takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toBigIntegerOrNull()

    private data class ReannouncementPlan(
        val relation: BidNoticeReannouncementRelation,
        val event: BidNoticeAlertEventRecord,
    )

    private data class CandidateOrder(
        val fact: BidNoticeEventNoticeFact,
        val publishedAt: OffsetDateTime,
        val numericOrder: BigInteger,
    )

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeAlertEventRecordingService::class.java)
        private const val MAX_BODY_LENGTH = 5000
        private const val MAX_LOGGED_UNRESOLVED_KEYS = 20
    }
}
