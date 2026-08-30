package kr.co.mate.mate_api.domain.companyprofile.proposal

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import java.time.LocalDate

/** 회사에 현재 저장된 법적 기본정보를 증명서 후보와 비교하기 위한 값이다. */
data class CompanyProfileBasicInformationCurrent(
    val companyName: String?,
    val representativeName: String?,
    val openingDate: LocalDate?,
    val fullAddress: String?,
)

/** 공식 검증을 통과한 사업자등록증명에서 읽은 회사 기본정보를 담는다. */
data class CompanyProfileBasicInformationCertificate(
    val companyName: String,
    val representativeName: String,
    val openingDate: LocalDate,
    val fullAddress: String,
) {
    init {
        require(companyName.isNotBlank()) { "Certificate company name must not be blank" }
        require(representativeName.isNotBlank()) { "Certificate representative name must not be blank" }
        require(fullAddress.isNotBlank()) { "Certificate full address must not be blank" }
    }
}

/** 회사 기본정보 한 항목의 현재값과 새 값을 담는 변경 제안이다. */
data class CompanyProfileBasicInformationProposalChange(
    val field: CompanyProfileBasicInformationField,
    val action: CompanyProfileChangeAction,
    val beforeValue: String?,
    val afterValue: String,
)

/** 현재 공식 회사정보와 검증된 증명서 값을 비교해 달라진 항목만 고른다. */
object CompanyProfileBasicInformationProposalPolicy {
    /** 화면 표시와 승인 처리에서 항상 같은 순서로 사용할 변경 목록을 만든다. */
    fun plan(
        current: CompanyProfileBasicInformationCurrent,
        certificate: CompanyProfileBasicInformationCertificate,
    ): List<CompanyProfileBasicInformationProposalChange> =
        listOfNotNull(
            change(
                CompanyProfileBasicInformationField.COMPANY_NAME,
                current.companyName.meaningful(),
                certificate.companyName,
            ),
            change(
                CompanyProfileBasicInformationField.REPRESENTATIVE_NAME,
                current.representativeName.meaningful(),
                certificate.representativeName,
            ),
            change(
                CompanyProfileBasicInformationField.OPENING_DATE,
                current.openingDate?.toString(),
                certificate.openingDate.toString(),
            ),
            change(
                CompanyProfileBasicInformationField.BASE_ADDRESS,
                CompanyProfileBasicInformationValuePolicy.normalizeAddress(current.fullAddress),
                requireNotNull(CompanyProfileBasicInformationValuePolicy.normalizeAddress(certificate.fullAddress)),
            ),
        )

    private fun change(
        field: CompanyProfileBasicInformationField,
        beforeValue: String?,
        afterValue: String,
    ): CompanyProfileBasicInformationProposalChange? {
        if (beforeValue == afterValue) return null
        return CompanyProfileBasicInformationProposalChange(
            field = field,
            action = if (beforeValue == null) CompanyProfileChangeAction.ADD else CompanyProfileChangeAction.UPDATE,
            beforeValue = beforeValue,
            afterValue = afterValue,
        )
    }

    private fun String?.meaningful(): String? = this?.takeIf(String::isNotBlank)
}
