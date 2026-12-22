package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeBaseAmountSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListRowKind
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListRowResult
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowReadModel
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountAvailabilityPolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.math.BigDecimal

/** 관리자 표시 행의 identity와 기초금액 availability를 application 계약으로 투영한다. */
@Component
class AdminBidNoticeListRowProjector {
    /** Raw row와 공고별 기초금액 summary의 불변식을 검산하고 표시 가능한 행을 반환한다. */
    fun project(
        row: AdminBidNoticeListRowReadModel,
        bidType: BidType,
        baseAmountSummary: AdminBidNoticeBaseAmountSummaryResult,
    ): AdminBidNoticeListRowResult {
        validateCommon(row, bidType, baseAmountSummary)
        val availability =
            if (row.bidClsfcNo == null) {
                noticeAvailability(row, bidType, baseAmountSummary)
            } else {
                classificationAvailability(row, bidType, baseAmountSummary)
            }
        val baseAmount = row.baseAmount.takeIf { availability == BidNoticeValueAvailability.PROVIDED }
        return AdminBidNoticeListRowResult(
            kind = if (row.bidClsfcNo == null) AdminBidNoticeListRowKind.NOTICE else AdminBidNoticeListRowKind.CLASSIFICATION,
            bidClsfcNo = row.bidClsfcNo,
            knownClassificationCount = row.knownClassificationCount,
            observedAt = row.observedAt,
            baseAmount = baseAmount,
            baseAmountAvailability = availability,
        )
    }

    /** 행과 공고별 summary가 공유해야 하는 유형·count·금액 범위 불변식을 검산한다. */
    private fun validateCommon(
        row: AdminBidNoticeListRowReadModel,
        bidType: BidType,
        summary: AdminBidNoticeBaseAmountSummaryResult,
    ) {
        if (row.notice.bidType != bidType) {
            throw consistencyError("관리자 표시 행의 공고 유형이 일치하지 않습니다. bidNoticeId=${row.notice.id}")
        }
        if (row.knownClassificationCount != summary.knownClassificationCount) {
            throw consistencyError("관리자 표시 행과 기초금액 summary의 분류 개수가 일치하지 않습니다. bidNoticeId=${row.notice.id}")
        }
        if (row.baseAmount != null && row.baseAmount.signum() < 0) {
            throw consistencyError("관리자 표시 행의 기초금액이 음수입니다. bidNoticeId=${row.notice.id}")
        }
        if (summary.providedValueCount < 0 || summary.providedValueCount > expectedMaximumProvidedCount(bidType, summary)) {
            throw consistencyError("관리자 표시 행의 제공 값 개수가 범위를 벗어났습니다. bidNoticeId=${row.notice.id}")
        }
        if (row.baseAmount != null && summary.providedValueCount == 0) {
            throw consistencyError("관리자 표시 행 값과 기초금액 summary가 일치하지 않습니다. bidNoticeId=${row.notice.id}")
        }
        if (
            row.baseAmount != null &&
            (
                summary.minBaseAmount == null ||
                    summary.maxBaseAmount == null ||
                    row.baseAmount < summary.minBaseAmount ||
                    row.baseAmount > summary.maxBaseAmount
            )
        ) {
            throw consistencyError("관리자 표시 행 값이 기초금액 summary 범위를 벗어났습니다. bidNoticeId=${row.notice.id}")
        }
    }

    /** NOTICE scope 공사는 한 값, CLASSIFICATION scope는 알려진 분류 수까지만 제공할 수 있다. */
    private fun expectedMaximumProvidedCount(
        bidType: BidType,
        summary: AdminBidNoticeBaseAmountSummaryResult,
    ): Int = if (bidType == BidType.CONSTRUCTION) 1 else summary.knownClassificationCount

    /** NOTICE singleton의 공고 유형별 scope와 complete snapshot 의미를 availability로 해석한다. */
    private fun noticeAvailability(
        row: AdminBidNoticeListRowReadModel,
        bidType: BidType,
        summary: AdminBidNoticeBaseAmountSummaryResult,
    ): BidNoticeValueAvailability {
        if (row.knownClassificationCount != 0 || row.observedAt != null) {
            throw consistencyError("NOTICE 관리자 표시 행의 identity facts가 올바르지 않습니다. bidNoticeId=${row.notice.id}")
        }
        return if (bidType == BidType.CONSTRUCTION) {
            if (summary.scope != BidNoticeBaseAmountScope.NOTICE) {
                throw consistencyError("공사 관리자 표시 행의 scope가 NOTICE가 아닙니다. bidNoticeId=${row.notice.id}")
            }
            if (summary.classificationCatalogAvailability != BidNoticeValueAvailability.NOT_APPLICABLE) {
                throw consistencyError("공사 관리자 표시 행에 분류 catalog availability가 적용됐습니다. bidNoticeId=${row.notice.id}")
            }
            if (!sameAmount(summary.singleBaseAmount, row.baseAmount)) {
                throw consistencyError("공사 NOTICE 값과 summary가 일치하지 않습니다. bidNoticeId=${row.notice.id}")
            }
            BidNoticeBaseAmountAvailabilityPolicy.notice(row.baseAmount != null, summary.lastCompleteSnapshotAt)
        } else {
            if (summary.scope != BidNoticeBaseAmountScope.CLASSIFICATION) {
                throw consistencyError("물품·용역 관리자 표시 행의 scope가 CLASSIFICATION이 아닙니다. bidNoticeId=${row.notice.id}")
            }
            if (row.baseAmount != null) {
                throw consistencyError("0분류 관리자 표시 행에 기초금액 값이 있습니다. bidNoticeId=${row.notice.id}")
            }
            when (summary.classificationCatalogAvailability) {
                BidNoticeValueAvailability.NOT_EVALUATED -> BidNoticeValueAvailability.NOT_EVALUATED
                BidNoticeValueAvailability.SOURCE_NOT_PROVIDED -> BidNoticeValueAvailability.NOT_APPLICABLE
                else -> throw consistencyError("0분류 관리자 표시 행의 catalog availability가 올바르지 않습니다. bidNoticeId=${row.notice.id}")
            }
        }
    }

    /** Canonical 분류 identity의 관찰시각과 complete snapshot 경계로 availability를 계산한다. */
    private fun classificationAvailability(
        row: AdminBidNoticeListRowReadModel,
        bidType: BidType,
        summary: AdminBidNoticeBaseAmountSummaryResult,
    ): BidNoticeValueAvailability {
        val identity = requireNotNull(row.bidClsfcNo)
        if (bidType == BidType.CONSTRUCTION || summary.scope != BidNoticeBaseAmountScope.CLASSIFICATION) {
            throw consistencyError("CLASSIFICATION 관리자 표시 행의 공고 유형 또는 scope가 올바르지 않습니다. bidNoticeId=${row.notice.id}")
        }
        if (!BidNoticeClassificationIdentityPolicy.isCanonical(identity)) {
            throw consistencyError("관리자 표시 행의 분류번호가 canonical 형식이 아닙니다. bidNoticeId=${row.notice.id}, bidClsfcNo=$identity")
        }
        if (row.knownClassificationCount < 1 || summary.classificationCatalogAvailability != BidNoticeValueAvailability.PROVIDED) {
            throw consistencyError("CLASSIFICATION 관리자 표시 행의 catalog facts가 올바르지 않습니다. bidNoticeId=${row.notice.id}")
        }
        val observedAt =
            row.observedAt
                ?: throw consistencyError("CLASSIFICATION 관리자 표시 행의 관찰시각이 없습니다. bidNoticeId=${row.notice.id}")
        return BidNoticeBaseAmountAvailabilityPolicy.classification(row.baseAmount != null, summary.lastCompleteSnapshotAt, observedAt)
    }

    /** 소수 기초금액은 1578.86과 1578.860처럼 자릿수만 다를 수 있어 숫자 크기로 같은지 판단한다. 둘 다 없으면 같다. */
    private fun sameAmount(
        left: BigDecimal?,
        right: BigDecimal?,
    ): Boolean = if (left == null || right == null) left == right else left.compareTo(right) == 0

    private fun consistencyError(message: String) = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
