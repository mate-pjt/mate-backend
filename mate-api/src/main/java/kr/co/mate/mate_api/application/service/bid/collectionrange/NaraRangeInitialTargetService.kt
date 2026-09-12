package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTarget
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetPhase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNotice
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDetailReadPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetInsert
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetSnapshot
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetStorePort
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialASelectionFact
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialASelectionPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialRequestKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 초기 상세 선택을 오케스트레이션한다. 현재 owner 잠금 아래 기존 ledger와 marker를 원자 저장한다. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class NaraRangeInitialTargetService(
    private val attempts: NaraRangeAttemptPort,
    private val notices: NaraRangeDetailReadPort,
    private val store: NaraRangeInitialTargetStorePort,
    private val fence: NaraRangeWriteFenceService,
    private val clock: Clock,
) : NaraRangeInitialTargetUseCase {
    override fun create(command: NaraRangeInitialTargetCommand): NaraRangeInitialTargetResult {
        val identity = command.identity
        val expectedOperation =
            if (command.phase == NaraRangeInitialTargetPhase.BID_RESULT_SUMMARY) {
                NaraCollectionRunOperation.BID_RESULT
            } else {
                NaraCollectionRunOperation.BASE_AMOUNT
            }
        if (identity.operation != expectedOperation) invalid()
        val binding = attempts.findAttempt(identity.ownership.attemptId) ?: invalid()
        if (binding.targetIdentity.requestId != identity.requestId || binding.targetId != identity.targetId) invalid()
        val runId = identity.ownership.runId
        // 현재 시도의 저장 권한을 잠근 뒤에만 이전 선택을 반환하거나 새 대상을 만든다.
        val context = fence.beginForRun(runId, identity.ownership, expectedOperation)
        store.find(runId, command.phase.name)?.let {
            fence.verifyBeforeFinish(context)
            return result(command, it, true)
        }
        // 완료된 목록에 실제 포함된 공고 전체를 읽으며 A는 BASE worker 확정 결과를 먼저 검산한다.
        val all = allNotices(runId)
        val selection =
            if (command.phase == NaraRangeInitialTargetPhase.A_VALUE) {
                selectA(runId, all)
            } else {
                all.map { it.bidNoticeId }.toSet() to 0
            }
        val selected = all.filter { it.bidNoticeId in selection.first }
        // 대상과 선택 기록을 함께 보관한 뒤 만료·다른 처리권으로의 변경 여부를 다시 확인한다.
        val snapshot =
            store.insert(
                runId,
                command.phase.name,
                all.size,
                selection.second,
                selected.map { target(command.phase, runId, it) },
                OffsetDateTime.now(clock),
            )
        fence.verifyBeforeFinish(context)
        return result(command, snapshot, false)
    }

    /** 이번 실행의 고정 공고를 keyset으로 끝까지 읽고 중복·진행하지 않는 cursor는 손상으로 거절한다. */
    private fun allNotices(runId: Long): List<NaraRangeNotice> {
        val result = mutableListOf<NaraRangeNotice>()
        var after: Long? = null
        do {
            val page = notices.notices(runId, after, 1000)
            result += page
            if (page.isEmpty()) break
            val next = page.last().bidNoticeId
            if (after != null && next <= after) invalid()
            after = next
        } while (page.size == 1000)
        if (result.map { it.bidNoticeId }.toSet().size != result.size) invalid()
        return result
    }

    /** BASE 대상 전체의 종료 여부를 검산한다. 미종료면 선택을 미루고 실패·적용 불명은 blocked로 남긴다. */
    private fun selectA(
        runId: Long,
        notices: List<NaraRangeNotice>,
    ): Pair<Set<Long>, Int> {
        val base = store.find(runId, NaraRangeInitialTargetPhase.BASE_AMOUNT.name) ?: conflict()
        val observations = store.aObservations(runId)
        if (base.noticeCount != notices.size ||
            observations.size != notices.size ||
            observations.map { it.bidNoticeId }.toSet() != notices.map { it.bidNoticeId }.toSet()
        ) {
            invalid()
        }
        val selected =
            NaraRangeInitialASelectionPolicy.select(
                observations.map {
                    NaraRangeInitialASelectionFact(
                        it.bidNoticeId,
                        nullableEnum<NaraSourcePayloadJobStatus>(it.baseJobStatus),
                        it.baseExternalFailure,
                        it.applicable,
                        nullableEnum<BidNoticeAValueAcquisitionStatus>(it.acquisitionStatus),
                    )
                },
            ) ?: conflict()
        return selected.selectedNoticeIds to selected.blockedCount
    }

    /** 공고 업무와 선택 단계에 맞는 기존 원천 operation·멱등 키를 만들며 재확인 시각을 합성하지 않는다. */
    private fun target(
        phase: NaraRangeInitialTargetPhase,
        runId: Long,
        notice: NaraRangeNotice,
    ): NaraRangeInitialTargetInsert {
        val source =
            when (phase) {
                NaraRangeInitialTargetPhase.BASE_AMOUNT -> BidNoticeBaseAmountSourceOperation.BASE_AMOUNT.name
                NaraRangeInitialTargetPhase.A_VALUE -> BidNoticeBaseAmountSourceOperation.A_VALUE.name
                NaraRangeInitialTargetPhase.BID_RESULT_SUMMARY ->
                    when (notice.businessType) {
                        BidType.CONSTRUCTION -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK.name
                        BidType.GOODS -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_THNG.name
                        BidType.SERVICE -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_SERVC.name
                    }
            }
        val key =
            if (phase == NaraRangeInitialTargetPhase.BID_RESULT_SUMMARY) {
                NaraRangeInitialRequestKey.summary(runId, notice.bidNoticeId)
            } else {
                NaraRangeInitialRequestKey.baseAmount(runId, notice.bidNoticeId, BidNoticeBaseAmountCollectionTargetType.valueOf(source))
            }
        return NaraRangeInitialTargetInsert(notice.bidNoticeId, notice.businessType, source, key)
    }

    private fun result(
        command: NaraRangeInitialTargetCommand,
        snapshot: NaraRangeInitialTargetSnapshot,
        duplicate: Boolean,
    ) = NaraRangeInitialTargetResult(
        command.identity.ownership.runId,
        command.identity.operation,
        command.phase,
        snapshot.selectedAt,
        snapshot.selectedTargetCount,
        snapshot.blockedNoticeCount,
        snapshot.targets.map {
            NaraRangeInitialTarget(
                it.targetId,
                it.bidNoticeId,
                it.bidNoticeNo,
                it.bidNoticeOrder,
                it.businessType,
                if (command.phase !=
                    NaraRangeInitialTargetPhase.BID_RESULT_SUMMARY
                ) {
                    BidNoticeBaseAmountSourceOperation.valueOf(it.sourceOperation)
                } else {
                    null
                },
                if (command.phase ==
                    NaraRangeInitialTargetPhase.BID_RESULT_SUMMARY
                ) {
                    BidNoticeResultSourceOperation.valueOf(it.sourceOperation)
                } else {
                    null
                },
                it.requestKey,
            )
        },
        duplicate,
    )

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)

    /** 미관측 null은 보존하되 저장된 알 수 없는 상태 문자열을 미관측으로 숨기지 않는다. */
    private inline fun <reified T : Enum<T>> nullableEnum(value: String?): T? =
        value?.let { raw -> enumValues<T>().firstOrNull { it.name == raw } ?: invalid() }

    private fun conflict(): Nothing = throw MateException(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
}
