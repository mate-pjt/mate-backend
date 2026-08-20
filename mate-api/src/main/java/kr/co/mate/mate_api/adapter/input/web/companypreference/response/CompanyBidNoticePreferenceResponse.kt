package kr.co.mate.mate_api.adapter.input.web.companypreference.response

import kr.co.mate.mate_api.application.port.input.companypreference.CompanyBidNoticePreferenceResult
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange

/** 미설정 NULL과 명시적 enum을 그대로 공개하는 마이페이지 회사 선호 응답이다. */
data class CompanyBidNoticePreferenceResponse(
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
)

/** application 결과를 enum 한 필드의 공개 응답으로 변환한다. */
fun CompanyBidNoticePreferenceResult.toResponse(): CompanyBidNoticePreferenceResponse =
    CompanyBidNoticePreferenceResponse(preferredBidNoticeAmountRange)
