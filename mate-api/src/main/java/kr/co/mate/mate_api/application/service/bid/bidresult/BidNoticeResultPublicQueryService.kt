package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantPageResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionResult
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPublicQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionScope
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelection
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionQuery
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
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

/** 사용자에게 공개된 공고의 개찰·낙찰 결과와 참여업체 목록을 요청 범위에 맞게 조립한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidNoticeResultPublicQueryService(
    private val selectionResolver: BidNoticeClassificationSelectionResolver,
    private val queryPort: BidNoticeResultPublicQueryPort,
    private val clock: Clock,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) : BidNoticeResultPublicQueryUseCase,
    BidNoticeResultParticipantQueryUseCase {
    private val rebidNoPattern = Regex("^[0-9]{3}$")

    /** 선택한 분류와 공고 업무 유형을 같은 조회 시점에서 확인해 개찰 결과를 조립한다. */
    override fun get(query: BidNoticeResultPublicQuery): BidNoticeResultSectionResult {
        validateId(query.bidNoticeId, "공고 ID")
        val selection =
            selectionResolver.resolve(
                BidNoticeClassificationSelectionQuery(query.bidNoticeId, query.bidClsfcNo),
            )
        val condition = selection.toSectionCondition()
        val readModel =
            queryPort.findSection(condition)
                ?: notFound(query.bidNoticeId, null)
        validateSection(readModel, condition)
        val display = BidNoticeResultDisplayPolicy.project(readModel.collectionFacts, readModel.results.isNotEmpty())
        val resultsByClassification = readModel.results.groupBy { it.bidClassificationNo }
        val classificationStates =
            readModel.classificationFacts.map { facts ->
                val classificationDisplay =
                    BidNoticeResultDisplayPolicy.projectClassification(
                        facts,
                        resultsByClassification[facts.bidClassificationNo].orEmpty().isNotEmpty(),
                    )
                BidNoticeResultSectionResult.ClassificationResultState(
                    bidClassificationNo = facts.bidClassificationNo,
                    completeness = classificationDisplay.completeness,
                    sectionCollectionState = classificationDisplay.collectionState,
                )
            }
        return BidNoticeResultSectionResult(
            bidNoticeId = readModel.bidNoticeId,
            sectionCollectionState = display.collectionState,
            completeness = display.completeness,
            noticeLevelState =
                if (display.completeness ==
                    BidNoticeResultSectionCompleteness.NOT_PUBLISHED &&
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
            classificationStates = classificationStates,
        )
    }

    /** 공고의 전체 분류와 사용자가 선택한 조회 범위를 구분해 데이터베이스 검색 조건을 만든다. */
    private fun BidNoticeClassificationSelection.toSectionCondition(): BidNoticeResultSectionCondition =
        when (this) {
            is BidNoticeClassificationSelection.Notice ->
                BidNoticeResultSectionCondition(bidNoticeId, businessType, emptyList(), BidNoticeResultSectionScope.NOTICE)
            is BidNoticeClassificationSelection.AllClassifications ->
                BidNoticeResultSectionCondition(
                    bidNoticeId,
                    businessType,
                    classifications.map { it.bidClsfcNo },
                    BidNoticeResultSectionScope.ALL_CLASSIFICATIONS,
                )
            is BidNoticeClassificationSelection.SelectedClassification ->
                BidNoticeResultSectionCondition(
                    bidNoticeId,
                    businessType,
                    classifications.map { it.bidClsfcNo },
                    BidNoticeResultSectionScope.SELECTED_CLASSIFICATION,
                    classification.bidClsfcNo,
                )
        }

    /** 요청한 공고에 실제로 속한 개찰 회차의 참여업체를 페이지로 조회한다. */
    override fun get(query: BidNoticeResultParticipantQuery): BidNoticeResultParticipantPageResult {
        validateId(query.bidNoticeId, "공고 ID")
        validateId(query.bidResultId, "개찰 결과 ID")
        if (query.page < 0 || query.size !in 1..MAX_PAGE_SIZE) invalidInput("page는 0 이상이고 size는 1..100이어야 합니다.")
        val offsetLong = query.page.toLong() * query.size.toLong()
        if (offsetLong > Int.MAX_VALUE) invalidInput("요청한 참여업체 페이지 범위가 너무 큽니다.")
        // 공고 공개를 결과 회차보다 먼저 확인해 공개 전 공고에 개찰결과가 있는지 드러나지 않게 한다.
        publicationGuard.requirePublished(query.bidNoticeId)
        val readModel =
            queryPort.findParticipants(
                BidNoticeResultParticipantPageCondition(
                    bidNoticeId = query.bidNoticeId,
                    bidResultId = query.bidResultId,
                    offset = offsetLong.toInt(),
                    size = query.size,
                ),
            ) ?: notFound(query.bidNoticeId, query.bidResultId)
        if (readModel.bidNoticeId != query.bidNoticeId || readModel.bidResultId != query.bidResultId) {
            internalError("참여업체 조회 결과의 공고·개찰 결과 ID가 요청과 일치하지 않습니다.")
        }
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

    /** 공고 ID와 전체·응답 결과의 ID·분류·회차·정렬이 요청한 공고와 분류 범위에 정확히 일치하는지 검산한다. */
    private fun validateSection(
        readModel: BidNoticeResultSectionReadModel,
        condition: BidNoticeResultSectionCondition,
    ) {
        if (readModel.bidNoticeId != condition.bidNoticeId) {
            internalError("공개 결과 read model의 공고 ID가 query condition과 일치하지 않습니다.")
        }
        val canonical = condition.canonicalBidClassificationNos
        if (canonical.distinct().size != canonical.size ||
            canonical != canonical.sortedWith(BidNoticeClassificationIdentityPolicy.comparator)
        ) {
            internalError("공개 결과 canonical 분류 목록이 중복되었거나 정렬되지 않았습니다.")
        }
        if (canonical.any { !BidNoticeResultClassificationIdentityPolicy.isValid(condition.businessType, it) }) {
            internalError("공개 결과 canonical 분류 identity가 업무 유형과 일치하지 않습니다.")
        }
        val requested =
            when (condition.scope) {
                BidNoticeResultSectionScope.NOTICE -> {
                    if (condition.businessType != BidType.CONSTRUCTION ||
                        canonical.isNotEmpty() ||
                        condition.selectedBidClassificationNo != null
                    ) {
                        internalError("NOTICE 결과 scope가 공사 canonical 계약과 일치하지 않습니다.")
                    }
                    emptyList()
                }
                BidNoticeResultSectionScope.ALL_CLASSIFICATIONS -> {
                    if (condition.businessType == BidType.CONSTRUCTION || condition.selectedBidClassificationNo != null) {
                        internalError("전체 분류 결과 scope가 업무 유형과 일치하지 않습니다.")
                    }
                    canonical
                }
                BidNoticeResultSectionScope.SELECTED_CLASSIFICATION -> {
                    val selected = condition.selectedBidClassificationNo
                    if (condition.businessType == BidType.CONSTRUCTION || canonical.count { it == selected } != 1) {
                        internalError("선택 분류 결과 scope가 full canonical catalog와 일치하지 않습니다.")
                    }
                    listOf(requireNotNull(selected))
                }
            }
        val allIdentities = readModel.allActiveResultIdentities
        if (readModel.hasAnyNoticeResults != allIdentities.isNotEmpty()) {
            internalError("공고 전체 결과 존재 facts와 active result identity가 일치하지 않습니다.")
        }
        if (allIdentities.any { it.bidResultId <= 0L } || allIdentities.distinctBy { it.bidResultId }.size != allIdentities.size) {
            internalError("공개 결과 전체 identity의 result ID가 비양수이거나 중복되었습니다.")
        }
        allIdentities.forEach { identity ->
            if (!BidNoticeResultClassificationIdentityPolicy.isValid(condition.businessType, identity.bidClassificationNo)) {
                internalError("공개 결과 입찰분류번호가 업무 유형과 일치하지 않습니다. value=${identity.bidClassificationNo}")
            }
            if (!rebidNoPattern.matches(identity.rebidNo)) {
                internalError("공개 결과 재입찰번호 형식이 올바르지 않습니다. value=${identity.rebidNo}")
            }
            if (condition.businessType != BidType.CONSTRUCTION && identity.bidClassificationNo !in canonical) {
                internalError("공개 결과 입찰분류번호가 full canonical catalog 밖에 있습니다.")
            }
        }
        if (allIdentities.groupBy { it.bidClassificationNo to it.rebidNo }.any { it.value.size != 1 }) {
            internalError("공개 결과 section에 동일 분류·회차 identity가 두 건 이상 있습니다.")
        }
        val resultComparator =
            compareBy<BidNoticeResultSectionReadModel.ResultIdentity>({ it.bidClassificationNo.length }, { it.bidClassificationNo })
                .thenByDescending { it.rebidNo }
                .thenByDescending { it.bidResultId }
        if (allIdentities != allIdentities.sortedWith(resultComparator)) internalError("공개 결과 전체 identity 정렬이 올바르지 않습니다.")
        val expectedScopedIdentities =
            allIdentities.filter {
                condition.scope == BidNoticeResultSectionScope.NOTICE || it.bidClassificationNo in requested
            }
        val resultIds = readModel.results.map { it.bidResultId }
        if (resultIds.any { it <= 0L } || resultIds.distinct().size != resultIds.size) {
            internalError("공개 결과 response summary의 result ID가 비양수이거나 중복되었습니다.")
        }
        if (resultIds != expectedScopedIdentities.map { it.bidResultId }) {
            internalError("공개 결과 response scope가 전체 active identity와 일치하지 않습니다.")
        }
        readModel.results.zip(expectedScopedIdentities).forEach { (result, identity) ->
            if (
                result.bidResultId != identity.bidResultId ||
                result.bidClassificationNo != identity.bidClassificationNo ||
                result.rebidNo != identity.rebidNo
            ) {
                internalError("공개 결과 summary identity가 전체 active identity와 일치하지 않습니다.")
            }
        }
        if (readModel.classificationFacts.map { it.bidClassificationNo } != requested) {
            internalError("공개 결과 classification facts가 requested canonical scope와 일치하지 않습니다.")
        }
        readModel.classificationFacts.forEach { facts ->
            if (facts.hasResults != readModel.results.any { it.bidClassificationNo == facts.bidClassificationNo }) {
                internalError("분류 result 존재 facts와 실제 response result가 일치하지 않습니다.")
            }
        }
        if (allIdentities.isNotEmpty() && readModel.noticeRecheck != null) {
            internalError("결과가 존재하는 section에 notice-level recheck가 섞였습니다.")
        }
        readModel.results.forEach { result ->
            if (!BidNoticeResultClassificationIdentityPolicy.isValid(condition.businessType, result.bidClassificationNo)) {
                internalError(
                    "공개 결과 입찰분류번호가 업무 유형과 일치하지 않습니다. " +
                        "businessType=${condition.businessType}, value=${result.bidClassificationNo}",
                )
            }
        }
        val expectedOrder =
            readModel.results.sortedWith(
                compareBy<BidNoticeResultSectionReadModel.ResultSummary>({ it.bidClassificationNo.length }, { it.bidClassificationNo })
                    .thenByDescending { it.rebidNo }
                    .thenByDescending { it.bidResultId },
            )
        if (readModel.results != expectedOrder) internalError("공개 결과 section 정렬이 올바르지 않습니다.")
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
            isWinner = isWinner,
        )

    private fun BidNoticeResultSectionReadModel.Winner.toResult(): BidNoticeResultSectionResult.Winner =
        BidNoticeResultSectionResult.Winner(
            companyName = companyName,
            businessNo = businessNo,
            ceoName = ceoName,
            address = address,
            phone = phone,
            successfulBidAmount = successfulBidAmount,
            successfulBidRate = successfulBidRate,
            successfulBidDate = successfulBidDate,
            otherWinners = otherWinners.map { it.toResult() },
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
