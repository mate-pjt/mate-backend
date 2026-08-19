package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantPageResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionResult
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPublicQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionReadModel
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelection
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionQuery
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
import kr.co.mate.mate_api.domain.bid.service.BidNoticeResultClassificationIdentityPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 공개 개찰·낙찰 section과 참여업체 page의 입력 및 응답 계약을 조립한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidNoticeResultPublicQueryService(
    private val selectionResolver: BidNoticeClassificationSelectionResolver,
    private val queryPort: BidNoticeResultPublicQueryPort,
    private val clock: Clock,
) : BidNoticeResultPublicQueryUseCase,
    BidNoticeResultParticipantQueryUseCase {
    /** optional 분류 selection과 업무유형을 같은 read snapshot에서 확정해 공개 결과 section을 조립한다. */
    override fun get(query: BidNoticeResultPublicQuery): BidNoticeResultSectionResult {
        validateId(query.bidNoticeId, "공고 ID")
        val selection =
            selectionResolver.resolve(
                BidNoticeClassificationSelectionQuery(query.bidNoticeId, query.bidClsfcNo),
            )
        val selectedBidClsfcNo = selection.selectedBidClsfcNo()
        val readModel =
            queryPort.findSection(
                BidNoticeResultSectionCondition(
                    bidNoticeId = selection.bidNoticeId,
                    bidClsfcNo = selectedBidClsfcNo,
                    businessType = selection.businessType,
                ),
            )
                ?: notFound(query.bidNoticeId, null)
        validateSection(readModel, selection.businessType, selectedBidClsfcNo)
        val display = BidNoticeResultDisplayPolicy.project(readModel.collectionFacts, readModel.results.isNotEmpty())
        return BidNoticeResultSectionResult(
            bidNoticeId = readModel.bidNoticeId,
            sectionCollectionState = display.collectionState,
            completeness = display.completeness,
            noticeLevelState =
                if (display.completeness ==
                    kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness.NOT_PUBLISHED &&
                    !readModel.hasAnyNoticeResults
                ) {
                    BidNoticeResultSectionResult.NoticeLevelState(
                        resultStatus = BidNoticeResultStatus.NOT_PUBLISHED,
                        plannedOpenAt = readModel.noticePlannedOpenAt.toApplicationOffset(),
                        recheck = readModel.noticeRecheck?.toResult(),
                    )
                } else {
                    null
                },
            results = readModel.results.map { it.toResult() },
        )
    }

    /** NOTICE와 전체 분류는 기존 전체 projection을, 특정 분류만 exact condition으로 변환한다. */
    private fun BidNoticeClassificationSelection.selectedBidClsfcNo(): String? =
        when (this) {
            is BidNoticeClassificationSelection.Notice,
            is BidNoticeClassificationSelection.AllClassifications,
            -> null
            is BidNoticeClassificationSelection.SelectedClassification -> classification.bidClsfcNo
        }

    /** 기존 endpoint 경계에서 공고의 latest result 소유권을 유지해 참여업체 page를 조회한다. */
    override fun get(query: BidNoticeResultParticipantQuery): BidNoticeResultParticipantPageResult {
        validateId(query.bidNoticeId, "공고 ID")
        validateId(query.bidResultId, "개찰 결과 ID")
        if (query.page < 0 || query.size !in 1..MAX_PAGE_SIZE) invalidInput("page는 0 이상이고 size는 1..100이어야 합니다.")
        val offsetLong = query.page.toLong() * query.size.toLong()
        if (offsetLong > Int.MAX_VALUE) invalidInput("요청한 참여업체 페이지 범위가 너무 큽니다.")
        val readModel =
            queryPort.findParticipants(
                BidNoticeResultParticipantPageCondition(
                    bidNoticeId = query.bidNoticeId,
                    bidResultId = query.bidResultId,
                    offset = offsetLong.toInt(),
                    size = query.size,
                ),
            ) ?: notFound(query.bidNoticeId, query.bidResultId)
        val totalPagesLong = if (readModel.totalElements == 0L) 0L else (readModel.totalElements - 1L) / query.size + 1L
        if (totalPagesLong > Int.MAX_VALUE) internalError("참여업체 전체 페이지 수가 Int 범위를 초과합니다.")
        val totalPages = totalPagesLong.toInt()
        return BidNoticeResultParticipantPageResult(
            bidNoticeId = readModel.bidNoticeId,
            bidResultId = readModel.bidResultId,
            bidClassificationNo = readModel.bidClassificationNo,
            rebidNo = readModel.rebidNo,
            participants = readModel.participants.map { it.toResult() },
            page = query.page,
            size = query.size,
            totalElements = readModel.totalElements,
            totalPages = totalPages,
            hasNext = query.page.toLong() + 1L < totalPagesLong,
        )
    }

    /** 결과 identity·정렬·selected 분류가 selection 업무유형과 일치하는지 검산한다. */
    private fun validateSection(
        readModel: BidNoticeResultSectionReadModel,
        businessType: BidType,
        selectedBidClsfcNo: String?,
    ) {
        if (readModel.results.isEmpty()) return
        if (readModel.noticeRecheck != null) internalError("결과가 존재하는 section에 notice-level recheck가 섞였습니다.")
        if (
            readModel.results
                .map { it.bidClassificationNo }
                .distinct()
                .size != readModel.results.size
        ) {
            internalError("공개 결과 section에 입찰분류별 결과가 두 건 이상 있습니다.")
        }
        readModel.results.forEach { result ->
            if (!BidNoticeResultClassificationIdentityPolicy.isValid(businessType, result.bidClassificationNo)) {
                internalError(
                    "공개 결과 입찰분류번호가 업무 유형과 일치하지 않습니다. " +
                        "businessType=$businessType, value=${result.bidClassificationNo}",
                )
            }
        }
        val expectedOrder =
            readModel.results.sortedWith { left, right ->
                BidNoticeClassificationIdentityPolicy.comparator.compare(
                    left.bidClassificationNo,
                    right.bidClassificationNo,
                )
            }
        if (readModel.results != expectedOrder) internalError("공개 결과 section 정렬이 올바르지 않습니다.")
        if (selectedBidClsfcNo != null && readModel.results.any { it.bidClassificationNo != selectedBidClsfcNo }) {
            internalError("선택한 입찰분류와 공개 결과 identity가 일치하지 않습니다.")
        }
    }

    private fun BidNoticeResultSectionReadModel.ResultSummary.toResult(): BidNoticeResultSectionResult.ResultSummary {
        val failing =
            when {
                resultStatus == BidNoticeResultStatus.UNSUCCESSFUL -> BidNoticeResultSectionResult.Failing(failingReason)
                failingReason != null -> internalError("UNSUCCESSFUL이 아닌 결과에 유찰 사유가 있습니다. resultId=$bidResultId")
                else -> null
            }
        return BidNoticeResultSectionResult.ResultSummary(
            bidResultId = bidResultId,
            bidClassificationNo = bidClassificationNo,
            rebidNo = rebidNo,
            resultStatus = resultStatus,
            plannedOpenAt = plannedOpenAt.toApplicationOffset(),
            actualOpenAt = actualOpenAt.toApplicationOffset(),
            participantCount = participantCount,
            openingResultMessage = openingResultMessage,
            openingFirstPlace = openingFirstPlace?.toResult(),
            winner = winner?.toResult(),
            failing = failing,
            rebid = rebid?.toResult(),
            recheck = recheck?.toResult(),
        )
    }

    private fun BidNoticeResultSectionReadModel.Participant.toResult() =
        BidNoticeResultSectionResult.Participant(
            rank = rank,
            companyName = companyName,
            ceoName = ceoName,
            bidAt = bidAt.toApplicationOffset(),
            bidRate = bidRate,
            bidAmount = bidAmount,
            resultRemark = resultRemark,
        )

    private fun BidNoticeResultSectionReadModel.Winner.toResult() =
        BidNoticeResultSectionResult.Winner(
            companyName = companyName,
            businessNo = businessNo,
            ceoName = ceoName,
            address = address,
            phone = phone,
            successfulBidAmount = successfulBidAmount,
            successfulBidRate = successfulBidRate,
            successfulBidDate = successfulBidDate,
        )

    private fun BidNoticeResultSectionReadModel.Rebid.toResult() =
        BidNoticeResultSectionResult.Rebid(
            previousBidResultId = previousBidResultId,
            previousRebidNo = previousRebidNo,
            reason = reason,
            bidDeadlineAt = bidDeadlineAt.toRequiredApplicationOffset(),
            openAt = openAt.toRequiredApplicationOffset(),
        )

    private fun BidNoticeResultSectionReadModel.Recheck.toResult() =
        BidNoticeResultSectionResult.Recheck(
            phase = phase,
            status = status,
            nextCheckAt = nextCheckAt.toApplicationOffset(),
        )

    private fun BidNoticeResultParticipantPageReadModel.Participant.toResult() =
        BidNoticeResultParticipantPageResult.Participant(
            rank = rank,
            companyName = companyName,
            ceoName = ceoName,
            bidAt = bidAt.toApplicationOffset(),
            bidRate = bidRate,
            bidAmount = bidAmount,
            resultRemark = resultRemark,
        )

    private fun OffsetDateTime?.toApplicationOffset(): OffsetDateTime? = this?.atZoneSameInstant(clock.zone)?.toOffsetDateTime()

    private fun OffsetDateTime.toRequiredApplicationOffset(): OffsetDateTime = atZoneSameInstant(clock.zone).toOffsetDateTime()

    private fun validateId(
        id: Long,
        label: String,
    ) {
        if (id <= 0) invalidInput("$label 는 양수여야 합니다.")
    }

    private fun notFound(
        bidNoticeId: Long,
        bidResultId: Long?,
    ): Nothing =
        throw MateException(
            GlobalErrorCode.RESOURCE_NOT_FOUND,
            if (bidResultId == null) {
                "입찰공고를 찾을 수 없습니다. id=$bidNoticeId"
            } else {
                "입찰공고의 최신 개찰 결과를 찾을 수 없습니다. bidNoticeId=$bidNoticeId, bidResultId=$bidResultId"
            },
        )

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun internalError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val MAX_PAGE_SIZE = 100
    }
}
