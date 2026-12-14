package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** 회사 등록 화면의 보고서 요약과 본인 번호 또는 현재 회사로 확인한 업종을 읽는다. */
interface SignupCompanyProfileReportQueryPort {
    /**
     * @param accountId 현재 로그인한 회원
     * @param businessNumber 등록하려는 사업자번호
     * @return 본인의 활성 연결에서 수집에 성공한 보유 업종
     */
    fun findRegisteredIndustries(
        accountId: Long,
        businessNumber: BusinessNumber,
    ): List<SignupRegisteredIndustryReadModel>

    /**
     * 가입을 위해 조회한 실적 중 다시 시도해야 하는 항목이 있는지 확인한다.
     * @param accountId 등록 제안을 요청한 회원
     * @param businessNumber 해당 회원의 증명서에서 검증한 사업자번호
     * @return 본인의 활성 연결에서 완료한 가입 조회의 실적 단계가 최종 실패한 경우만 참이다.
     *         연결이 없거나 조회가 진행 중이거나 자료가 없는 경우는 거짓이다.
     */
    fun hasFailedPerformanceLookup(
        accountId: Long,
        businessNumber: BusinessNumber,
    ): Boolean

    /** 현재 소속의 인증·편집 권한과 사업자번호가 일치하는 회사에서 최신 나라장터 자료로 확인된 보유 업종만 반환한다. */
    fun findCurrentCompanyIndustries(
        accountId: Long,
        companyId: Long,
        businessNumber: BusinessNumber,
    ): List<SignupRegisteredIndustryReadModel>

    /** SIGNUP step이 고정한 보고서 snapshot만 사용한다. */
    fun findPinned(
        businessNumber: BusinessNumber,
        snapshotId: UUID,
    ): SignupCompanyProfileReportReadModel?

    /** 문서 제안 조회 시점의 최신 정상 보고서를 사용한다. */
    fun findLatest(businessNumber: BusinessNumber): SignupCompanyProfileReportReadModel?
}

/** 보고서 원문 없이 가입 확인 화면에 필요한 단일 금액·대표면허·인증 상태를 반환한다. */
data class SignupCompanyProfileReportReadModel(
    val amountKrw: BigDecimal?,
    val representativeLicenseStatus: SignupCompanyEvidenceStatus,
    val capabilitySourceSnapshotDate: LocalDate?,
    val certifications: Map<ProcurementCompanyCertificationType, SignupCompanyCertificationReadModel>,
) {
    init {
        require(certifications.keys == ProcurementCompanyCertificationType.entries.toSet()) {
            "Signup certification result must contain the exact certification types"
        }
    }
}

/** 인증 종류 한 건의 tri-state와 실제 source row가 확인된 기준일이다. */
data class SignupCompanyCertificationReadModel(
    val status: SignupCompanyEvidenceStatus,
    val sourceSnapshotDate: LocalDate?,
)

/** 가입 확인 시 선택할 수 있는 활성 업종이다. */
data class SignupRegisteredIndustryReadModel(
    val industryId: Long,
    val code: String,
    val name: String,
)
