package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatusEvidence

/**
 * 가입 정보 수집과 등록 직전의 보완 조회에 같은 판정을 적용한다. 외부 호출은 저장 트랜잭션 전에 마친다.
 *
 * @receiver 국세청 사업자 상태 조회 경계
 * @param businessNumber 가입 연결에 저장된 사업자등록번호
 * @return 확인한 계속·휴업·폐업 상태. 연동 미설정과 조회 실패는 영업 중으로 간주하지 않고 null을 반환한다.
 */
internal fun NtsBusinessVerificationPort.findSignupBusinessStatus(businessNumber: String): NtsBusinessStatus? =
    try {
        val result = findStatus(businessNumber)
        NtsBusinessStatusEvidence(result.statusCode, result.checkedAt).status
    } catch (_: OfficialBusinessVerificationException) {
        null
    }
