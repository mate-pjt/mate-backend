package kr.co.mate.mate_api.application.port.input.companypreference

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange

/** 회사 희망 입찰공고 금액대를 조회하는 application 입력 경계다. */
fun interface GetCompanyBidNoticePreferenceUseCase {
    /** 요청 계정이 관리하는 회사의 현재 설정을 반환한다. */
    fun get(command: GetCompanyBidNoticePreferenceCommand): CompanyBidNoticePreferenceResult
}

/** 회사 희망 입찰공고 금액대를 수정하는 application 입력 경계다. */
fun interface UpdateCompanyBidNoticePreferenceUseCase {
    /** 요청 계정이 관리하는 회사의 설정을 명시한 값으로 갱신한다. */
    fun update(command: UpdateCompanyBidNoticePreferenceCommand): CompanyBidNoticePreferenceResult
}

/** 회사 선호 조회에 필요한 인증 계정과 path 회사를 전달한다. */
data class GetCompanyBidNoticePreferenceCommand(
    val accountId: Long,
    val companyId: Long,
)

/** 회사 선호 수정에 필요한 인증 계정·path 회사·필수 enum을 전달한다. */
data class UpdateCompanyBidNoticePreferenceCommand(
    val accountId: Long,
    val companyId: Long,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange,
)

/** 미설정 NULL과 명시적 ANY를 구분해 HTTP 경계로 반환하는 application 결과다. */
data class CompanyBidNoticePreferenceResult(
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
)
