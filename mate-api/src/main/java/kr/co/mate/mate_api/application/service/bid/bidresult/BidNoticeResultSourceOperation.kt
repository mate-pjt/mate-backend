package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType

/** 나라장터 낙찰정보서비스의 원천을 내부 처리 의미와 연결한다. */
enum class BidNoticeResultSourceOperation(
    val semanticGroup: BidNoticeResultSemanticGroup,
    val targetStage: BidNoticeResultTargetStage,
    val targetBinding: BidNoticeResultTargetBinding,
    val allowedRequestScopes: Set<BidNoticeResultRequestScope>,
    val allowedBusinessTypes: Set<BidType>,
    val versionPolicy: BidNoticeResultVersionPolicy,
) {
    GET_OPENG_RESULT_LIST_INFO_THNG(
        BidNoticeResultSemanticGroup.OPENING_SUMMARY,
        BidNoticeResultTargetStage.SUMMARY,
        BidNoticeResultTargetBinding.NOTICE,
        summaryScopes(),
        setOf(BidType.GOODS),
        BidNoticeResultVersionPolicy.OPTIONAL_INPUT_AT_OR_FETCHED_AT,
    ),
    GET_OPENG_RESULT_LIST_INFO_CNSTWK(
        BidNoticeResultSemanticGroup.OPENING_SUMMARY,
        BidNoticeResultTargetStage.SUMMARY,
        BidNoticeResultTargetBinding.NOTICE,
        summaryScopes(),
        setOf(BidType.CONSTRUCTION),
        BidNoticeResultVersionPolicy.OPTIONAL_INPUT_AT_OR_FETCHED_AT,
    ),
    GET_OPENG_RESULT_LIST_INFO_SERVC(
        BidNoticeResultSemanticGroup.OPENING_SUMMARY,
        BidNoticeResultTargetStage.SUMMARY,
        BidNoticeResultTargetBinding.NOTICE,
        summaryScopes(),
        setOf(BidType.SERVICE),
        BidNoticeResultVersionPolicy.OPTIONAL_INPUT_AT_OR_FETCHED_AT,
    ),
    GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT(
        BidNoticeResultSemanticGroup.PARTICIPANT,
        BidNoticeResultTargetStage.DETAIL,
        BidNoticeResultTargetBinding.RESULT,
        detailScopes(),
        allBusinessTypes(),
        BidNoticeResultVersionPolicy.FETCHED_AT,
    ),
    GET_SCSBID_LIST_STTUS_THNG(
        BidNoticeResultSemanticGroup.FINAL_AWARD,
        BidNoticeResultTargetStage.DETAIL,
        BidNoticeResultTargetBinding.NOTICE,
        detailScopes(),
        setOf(BidType.GOODS),
        BidNoticeResultVersionPolicy.REQUIRED_REGISTERED_AT,
    ),
    GET_SCSBID_LIST_STTUS_CNSTWK(
        BidNoticeResultSemanticGroup.FINAL_AWARD,
        BidNoticeResultTargetStage.DETAIL,
        BidNoticeResultTargetBinding.NOTICE,
        detailScopes(),
        setOf(BidType.CONSTRUCTION),
        BidNoticeResultVersionPolicy.REQUIRED_REGISTERED_AT,
    ),
    GET_SCSBID_LIST_STTUS_SERVC(
        BidNoticeResultSemanticGroup.FINAL_AWARD,
        BidNoticeResultTargetStage.DETAIL,
        BidNoticeResultTargetBinding.NOTICE,
        detailScopes(),
        setOf(BidType.SERVICE),
        BidNoticeResultVersionPolicy.REQUIRED_REGISTERED_AT,
    ),
    GET_OPENG_RESULT_LIST_INFO_FAILING(
        BidNoticeResultSemanticGroup.FAILING,
        BidNoticeResultTargetStage.DETAIL,
        BidNoticeResultTargetBinding.RESULT,
        detailScopes(),
        allBusinessTypes(),
        BidNoticeResultVersionPolicy.FETCHED_AT,
    ),
    GET_OPENG_RESULT_LIST_INFO_REBID(
        BidNoticeResultSemanticGroup.REBID,
        BidNoticeResultTargetStage.DETAIL,
        BidNoticeResultTargetBinding.RESULT,
        detailScopes(),
        allBusinessTypes(),
        BidNoticeResultVersionPolicy.FETCHED_AT,
    ),
    GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL(
        BidNoticeResultSemanticGroup.RESERVE_PRICE,
        BidNoticeResultTargetStage.DETAIL,
        BidNoticeResultTargetBinding.NOTICE,
        detailScopes(),
        setOf(BidType.GOODS),
        BidNoticeResultVersionPolicy.REQUIRED_INPUT_AT,
    ),
    GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL(
        BidNoticeResultSemanticGroup.RESERVE_PRICE,
        BidNoticeResultTargetStage.DETAIL,
        BidNoticeResultTargetBinding.NOTICE,
        detailScopes(),
        setOf(BidType.CONSTRUCTION),
        BidNoticeResultVersionPolicy.REQUIRED_INPUT_AT,
    ),
    GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL(
        BidNoticeResultSemanticGroup.RESERVE_PRICE,
        BidNoticeResultTargetStage.DETAIL,
        BidNoticeResultTargetBinding.NOTICE,
        detailScopes(),
        setOf(BidType.SERVICE),
        BidNoticeResultVersionPolicy.REQUIRED_INPUT_AT,
    ),
    ;

    fun supports(
        businessType: BidType,
        requestScope: BidNoticeResultRequestScope,
    ): Boolean = businessType in allowedBusinessTypes && requestScope in allowedRequestScopes
}

enum class BidNoticeResultSemanticGroup {
    OPENING_SUMMARY,
    PARTICIPANT,
    FINAL_AWARD,
    FAILING,
    REBID,
    RESERVE_PRICE,
}

enum class BidNoticeResultTargetStage {
    SUMMARY,
    DETAIL,
}

enum class BidNoticeResultTargetBinding {
    NOTICE,
    RESULT,
}

enum class BidNoticeResultRequestScope {
    WINDOW,
    BID_NOTICE,
}

enum class BidNoticeResultRecheckPhase {
    OPENING_RESULT,
    FINAL_AWARD,
}

enum class BidNoticeResultVersionPolicy {
    OPTIONAL_INPUT_AT_OR_FETCHED_AT,
    REQUIRED_REGISTERED_AT,
    REQUIRED_INPUT_AT,
    FETCHED_AT,
}

private fun summaryScopes() = setOf(BidNoticeResultRequestScope.WINDOW, BidNoticeResultRequestScope.BID_NOTICE)

private fun detailScopes() = setOf(BidNoticeResultRequestScope.BID_NOTICE)

private fun allBusinessTypes() = BidType.entries.toSet()
