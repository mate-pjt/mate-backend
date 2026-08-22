package kr.co.mate.mate_api.application.service.bid.classification

import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 공고 유형별 분류 선택, 소유권 검증과 overflow 없는 숫자 정렬을 담당한다. */
internal object BidNoticeClassificationSelectionPolicy {
    /** 조회된 catalog를 검증하고 후속 section이 그대로 사용할 선택 결과로 변환한다. */
    fun select(
        catalog: BidNoticeClassificationCatalogReadModel,
        requestedBidClsfcNo: String?,
    ): BidNoticeClassificationSelection {
        val classifications = catalog.validatedClassifications()
        return when (catalog.businessType) {
            BidType.CONSTRUCTION -> selectNotice(catalog, requestedBidClsfcNo)
            BidType.GOODS, BidType.SERVICE -> selectClassification(catalog, classifications, requestedBidClsfcNo)
        }
    }

    /** 공사는 분류 query를 받지 않고 NOTICE scope만 선택한다. */
    private fun selectNotice(
        catalog: BidNoticeClassificationCatalogReadModel,
        requestedBidClsfcNo: String?,
    ): BidNoticeClassificationSelection.Notice {
        if (requestedBidClsfcNo != null) {
            invalidInput("공사 공고는 입찰분류번호를 지원하지 않습니다.")
        }
        return BidNoticeClassificationSelection.Notice(catalog.bidNoticeId, catalog.businessType)
    }

    /** 물품·용역은 query 생략 시 전체 catalog를, query가 있으면 소유한 분류 하나를 선택한다. */
    private fun selectClassification(
        catalog: BidNoticeClassificationCatalogReadModel,
        classifications: List<BidNoticeClassification>,
        requestedBidClsfcNo: String?,
    ): BidNoticeClassificationSelection {
        if (requestedBidClsfcNo == null) {
            return BidNoticeClassificationSelection.AllClassifications(
                catalog.bidNoticeId,
                catalog.businessType,
                classifications,
            )
        }
        validateRequestClassificationNo(requestedBidClsfcNo)
        val selected =
            classifications.firstOrNull { it.bidClsfcNo == requestedBidClsfcNo }
                ?: throw MateException(
                    GlobalErrorCode.RESOURCE_NOT_FOUND,
                    "입찰공고의 분류를 찾을 수 없습니다. bidNoticeId=${catalog.bidNoticeId}",
                )
        return BidNoticeClassificationSelection.SelectedClassification(
            catalog.bidNoticeId,
            catalog.businessType,
            selected,
            classifications,
        )
    }

    /** 저장된 분류 identity와 관찰 근거를 검산하고 숫자 의미 순서로 고정한다. */
    private fun BidNoticeClassificationCatalogReadModel.validatedClassifications(): List<BidNoticeClassification> {
        val duplicate =
            items
                .groupingBy { it.bidClsfcNo }
                .eachCount()
                .entries
                .firstOrNull { it.value > 1 }
        if (duplicate != null) {
            consistencyError("분류 catalog에 중복 identity가 있습니다. bidClsfcNo=${duplicate.key}")
        }
        return items
            .map { item ->
                validateStoredClassificationNo(item.bidClsfcNo)
                BidNoticeClassification(item.bidClsfcNo, item.observedAt)
            }.sortedWith { left, right ->
                BidNoticeClassificationIdentityPolicy.comparator.compare(left.bidClsfcNo, right.bidClsfcNo)
            }
    }

    /** 외부 query는 trim이나 숫자 변환 없이 canonical 양의 10진 문자열만 허용한다. */
    private fun validateRequestClassificationNo(value: String) {
        if (!BidNoticeClassificationIdentityPolicy.isCanonical(value)) {
            invalidInput("입찰분류번호는 정규화된 양의 10진 문자열이어야 합니다.")
        }
    }

    /** 활성 projection의 비정규 분류번호는 사용자 입력 오류가 아닌 저장 정합성 오류다. */
    private fun validateStoredClassificationNo(value: String) {
        if (!BidNoticeClassificationIdentityPolicy.isCanonical(value)) {
            consistencyError("활성 분류번호가 정규화된 양의 10진 문자열이 아닙니다. value=$value")
        }
    }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
