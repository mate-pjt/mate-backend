package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationEdit
import java.time.OffsetDateTime

/** 회사 주력 업종 목록·대표 업종·주소·개업일을 호출자의 transaction 안에서 함께 바꾸는 persistence 경계다. */
fun interface CompanyBasicInformationUpdatePort {
    /**
     * 업종 코드를 모두 확인한 뒤에만 회사 값을 바꾼다.
     *
     * @param command 검증된 편집값, 다시 계산한 지역과 저장 시각
     * @return 저장했으면 [CompanyBasicInformationUpdateOutcome.Updated].
     *   회사가 없거나 삭제됐으면 [CompanyBasicInformationUpdateOutcome.CompanyNotFound],
     *   선택 가능한 업종이 아닌 코드가 있으면 [CompanyBasicInformationUpdateOutcome.UnknownIndustryCode],
     *   회사 인증 상태가 개업일 값을 허용하지 않으면 [CompanyBasicInformationUpdateOutcome.OpeningDateRequired] 또는
     *   [CompanyBasicInformationUpdateOutcome.OpeningDateNotAllowed]이며 이 경우들은 아무것도 바꾸지 않는다.
     */
    fun update(command: UpdateCompanyBasicInformationPersistenceCommand): CompanyBasicInformationUpdateOutcome
}

/** 회사 기본 정보 저장에 필요한 검증된 값과 요청 계정, 주소로 계산한 지역, 저장 시각이다. */
data class UpdateCompanyBasicInformationPersistenceCommand(
    val companyId: Long,
    /** 업종 변경 이력에 남길 확인 계정. */
    val accountId: Long,
    val edit: CompanyBasicInformationEdit,
    /** 새 기본 주소로 다시 계산한 지역 ID. 주소가 없거나 지역을 하나로 정할 수 없으면 null이다. */
    val regionId: Long?,
    val changedAt: OffsetDateTime,
) {
    override fun toString(): String = "UpdateCompanyBasicInformationPersistenceCommand(companyId=$companyId, values=[REDACTED])"
}

/** 회사 기본 정보 저장 결과다. */
sealed interface CompanyBasicInformationUpdateOutcome {
    /** 모든 값을 저장했다. */
    data object Updated : CompanyBasicInformationUpdateOutcome

    /** 삭제되지 않은 대상 회사가 없어 아무것도 바꾸지 않았다. */
    data object CompanyNotFound : CompanyBasicInformationUpdateOutcome

    /** 업종 마스터에 없거나 비활성인 코드가 있어 아무것도 바꾸지 않았다. */
    data object UnknownIndustryCode : CompanyBasicInformationUpdateOutcome

    /** 인증(VERIFIED) 회사는 개업일을 비울 수 없어 아무것도 바꾸지 않았다. */
    data object OpeningDateRequired : CompanyBasicInformationUpdateOutcome

    /** 미인증(UNVERIFIED) 회사는 개업일을 가질 수 없어 아무것도 바꾸지 않았다. */
    data object OpeningDateNotAllowed : CompanyBasicInformationUpdateOutcome
}
