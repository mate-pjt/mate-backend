package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountFailureEventInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResetCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResumeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateUpdateCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionFailureEventResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResumeLockResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.time.OffsetDateTime

/** 자동 단건 재확인의 기술 상태와 실패 감사 이력을 저장한다. */
interface BidNoticeBaseAmountCollectionRecoveryPort {
    /** 활성 공고와 BASE_AMOUNT Collection Run 작업이 모두 존재하는지 확인한다. */
    fun existsAutomaticFailureContext(
        collectionRunId: Long,
        bidNoticeId: Long,
    ): Boolean

    /** 같은 requestKey의 최초 실패만 저장하고 기존 이력이면 duplicate로 반환한다. */
    fun insertFailureEventIfAbsent(command: BidNoticeBaseAmountFailureEventInsertCommand): BidNoticeBaseAmountCollectionFailureEventResult

    /** 대상 상태 행을 필요할 때 만들고 현재 transaction에서 잠가 반환한다. */
    fun lockOrCreateTechnicalState(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
        createdAt: OffsetDateTime,
    ): BidNoticeBaseAmountTechnicalStateResult

    /** 중복 실패 보고 응답에 사용할 현재 기술 상태를 조회한다. */
    fun findTechnicalState(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): BidNoticeBaseAmountTechnicalStateResult?

    /** 잠근 대상 상태에 새로운 연속 실패와 backoff를 반영한다. */
    fun updateTechnicalState(command: BidNoticeBaseAmountTechnicalStateUpdateCommand)

    /** 기존 기술 상태가 있으면 성공 상태로 초기화하고 마지막 실패 감사 정보는 보존한다. */
    fun resetTechnicalState(command: BidNoticeBaseAmountTechnicalStateResetCommand)

    /** 운영자 재개를 위해 기술 상태와 활성 공고의 재확인 기준일을 같은 transaction에서 잠가 조회한다. */
    fun findResumeTargetForUpdate(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): BidNoticeBaseAmountTechnicalStateResumeLockResult?

    /** 잠근 NEEDS_REVIEW 상태를 ACTIVE로 재개하고 마지막 실패 감사 정보는 보존한다. */
    fun resumeTechnicalState(command: BidNoticeBaseAmountTechnicalStateResumeCommand)
}
