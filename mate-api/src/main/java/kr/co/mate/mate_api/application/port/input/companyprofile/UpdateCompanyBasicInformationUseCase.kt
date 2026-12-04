package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationAddress
import java.time.LocalDate

/** 마이페이지에서 회사 주력 업종·주소·개업일을 한 번에 저장하는 입력 경계다. */
fun interface UpdateCompanyBasicInformationUseCase {
    /**
     * 편집 권한을 확인한 뒤 주력 업종 목록과 대표 업종, 주소, 개업일을 하나의 transaction으로 저장한다.
     *
     * 하나라도 실패하면 아무 값도 바뀌지 않는다. 버전 확인은 하지 않으며 같은 회사의 저장은 차례로 처리되어
     * 마지막 저장이 남는다. 같은 요청을 다시 보내면 같은 상태가 된다.
     * 실패는 업무 오류로 알린다: 권한 부족·다른 회사는 403(CM005), 입력 규칙 위반·모르는 업종 코드는 400(C001),
     * 삭제된 회사는 404(CO001).
     *
     * @param command 요청 계정, 대상 회사와 화면 입력값
     * @return 저장 뒤 다시 읽은 회사 기본 정보
     */
    fun update(command: UpdateCompanyBasicInformationCommand): CompanyBasicProfileResult
}

/** 회사 기본 정보 저장에 필요한 요청 주체와 정리 전 화면 입력값이다. */
data class UpdateCompanyBasicInformationCommand(
    val accountId: Long,
    val companyId: Long,
    val rawIndustryCodes: List<String>,
    val rawPrimaryIndustryCode: String,
    val rawAddress: CompanyBasicInformationAddress?,
    val openingDate: LocalDate?,
) {
    override fun toString(): String = "UpdateCompanyBasicInformationCommand(accountId=$accountId, companyId=$companyId, values=[REDACTED])"
}
