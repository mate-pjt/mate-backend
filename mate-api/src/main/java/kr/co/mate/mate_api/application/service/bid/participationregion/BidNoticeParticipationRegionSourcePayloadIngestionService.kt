package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.service.bid.participationregion.event.ParticipationRegionSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 참가가능지역 원문 JSON을 멱등하게 저장하는 application service다.
 *
 * 신규 저장 데이터만 commit 이후 정규화 이벤트로 넘기고, 정규화 자체는 비동기 processing service가 담당한다.
 */
@Service
class BidNoticeParticipationRegionSourcePayloadIngestionService(
    private val sourcePayloadPort: BidNoticeParticipationRegionSourcePayloadPort,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) : BidNoticeParticipationRegionSourcePayloadIngestionUseCase {
    /**
     * 같은 requestKey가 이미 저장되어 있으면 기존 저장 결과를 반환하고, 신규 저장이면 정규화 이벤트를 발행한다.
     */
    @Transactional
    override fun ingest(
        command: BidNoticeParticipationRegionSourcePayloadIngestCommand,
    ): BidNoticeParticipationRegionSourcePayloadIngestResult {
        validateCommand(command)

        val saved = sourcePayloadPort.insertIfAbsent(command.toInsertCommand(savedAt = now(), zoneId = clock.zone))

        if (!saved.duplicate) {
            publishParticipationRegionReceived(saved.id)
        }

        return saved.toIngestResult()
    }

    /**
     * 신규 저장 데이터만 commit 이후 정규화 대상으로 전달한다.
     */
    private fun publishParticipationRegionReceived(sourcePayloadId: Long) {
        eventPublisher.publishEvent(
            MateEvent.create(
                payload = ParticipationRegionSourcePayloadReceivedPayload(sourcePayloadId),
                clock = clock,
            ),
        )
    }

    /**
     * 단건 조회와 window 조회는 원문 JSON 저장 row의 기준 공고번호 요구사항이 다르다.
     */
    private fun validateCommand(command: BidNoticeParticipationRegionSourcePayloadIngestCommand) {
        if (command.requestScope == BidNoticeParticipationRegionRequestScope.BID_NOTICE) {
            requireNotBlank(command.bidNtceNo, "requestScope가 BID_NOTICE이면 bidNtceNo는 필수입니다.")
            requireNotBlank(command.bidNtceOrd, "requestScope가 BID_NOTICE이면 bidNtceOrd는 필수입니다.")
        }

        val hasRunId = command.collectionRunId != null
        val hasOperation = command.collectionOperation != null
        if (command.requestScope == BidNoticeParticipationRegionRequestScope.WINDOW && (!hasRunId || !hasOperation)) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "requestScope가 WINDOW이면 collectionRunId와 collectionOperation은 필수입니다.")
        }
        if (hasRunId != hasOperation) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "collectionRunId와 collectionOperation은 함께 전달해야 합니다.")
        }
        if (command.collectionOperation != null && command.collectionOperation != NaraCollectionRunOperation.PARTICIPATION_REGION) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "참가가능지역 원문 JSON 저장은 PARTICIPATION_REGION 작업만 허용합니다.")
        }
    }

    private fun requireNotBlank(
        value: String?,
        message: String,
    ) {
        if (value.isNullOrBlank()) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
        }
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)
}
