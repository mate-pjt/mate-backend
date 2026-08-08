package kr.co.mate.mate_api.domain.bid.entity.enums

/** 나라장터 구매대상 품목 API와 업무 유형의 정확한 결합이다. */
enum class BidNoticePurchaseItemSourceOperation(
    val apiOperation: String,
    val businessType: BidType,
) {
    GOODS("getBidPblancListInfoThngPurchsObjPrdct", BidType.GOODS),
    SERVICE("getBidPblancListInfoServcPurchsObjPrdct", BidType.SERVICE),
    ;

    companion object {
        fun fromApiOperation(value: String): BidNoticePurchaseItemSourceOperation? = entries.firstOrNull { it.apiOperation == value }
    }
}

/** 한 자동 수집 target의 원문 또는 외부 실패 도착 상태다. */
enum class BidNoticePurchaseItemTargetOutcome { PENDING, SOURCE_RECEIVED, EXTERNAL_FAILED, NOTICE_DELETED }

/** 자동 수집 target을 현재 section에 반영한 결과다. */
enum class BidNoticePurchaseItemApplyResult { APPLIED, SUPERSEDED, FAILED_RETAINED, SKIPPED }

/** 운영자가 요청한 구매품목 일회성 재수집의 처리 상태다. */
enum class BidNoticePurchaseItemManualCollectionStatus {
    PENDING,
    PROCESSING,
    SUCCEEDED,
    NO_DATA,
    FAILED,
}

/** 현재 generation의 Airflow DAG 제출 소유권과 재시도 상태다. */
enum class BidNoticePurchaseItemManualTriggerStatus { PENDING, SUBMITTING, SUBMITTED, PERMANENT_FAILED }
