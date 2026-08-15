package kr.co.mate.mate_api.domain.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import java.time.OffsetDateTime
import java.util.UUID

/** nullable boolean certification 입력을 tri-state로 바꾸고 create·reactivate·update 전이를 결정한다. */
object CompanyCertificationManualPolicy {
    /** explicit null은 UNKNOWN이며 missing JSON key 검증은 transport 경계가 소유한다. */
    fun statusOf(value: Boolean?): CompanyProfileCertificationStatus =
        when (value) {
            true -> CompanyProfileCertificationStatus.YES
            false -> CompanyProfileCertificationStatus.NO
            null -> CompanyProfileCertificationStatus.UNKNOWN
        }

    /** row 부재·inactive는 expectedVersion 0만 허용하고 active는 exact version을 요구한다. */
    fun plan(
        current: CompanyCertificationManualCurrent?,
        expectedVersion: Long,
        status: CompanyProfileCertificationStatus,
    ): CompanyCertificationManualPlan =
        when {
            expectedVersion < 0L -> CompanyCertificationManualPlan.VersionConflict
            current == null && expectedVersion == 0L -> CompanyCertificationManualPlan.Insert(status)
            current == null -> CompanyCertificationManualPlan.VersionConflict
            !current.isActive && expectedVersion == 0L ->
                CompanyCertificationManualPlan.Reactivate(status, current.version + 1)
            !current.isActive -> CompanyCertificationManualPlan.VersionConflict
            expectedVersion == 0L || current.version != expectedVersion -> CompanyCertificationManualPlan.VersionConflict
            current.status == status && current.valueSource == CompanyProfileValueSource.ADMIN_MANUAL ->
                CompanyCertificationManualPlan.NoOp
            else -> CompanyCertificationManualPlan.Update(status, current.version + 1)
        }
}

/** 잠근 certification stable row의 전이 판단 값이다. */
data class CompanyCertificationManualCurrent(
    val id: UUID,
    val status: CompanyProfileCertificationStatus,
    val valueSource: CompanyProfileValueSource,
    val version: Long,
    val isActive: Boolean,
    val confirmedAt: OffsetDateTime,
)

/** certification row 상태와 expectedVersion에서 파생한 저장 계획이다. */
sealed interface CompanyCertificationManualPlan {
    data class Insert(
        val status: CompanyProfileCertificationStatus,
    ) : CompanyCertificationManualPlan

    data class Reactivate(
        val status: CompanyProfileCertificationStatus,
        val version: Long,
    ) : CompanyCertificationManualPlan

    data class Update(
        val status: CompanyProfileCertificationStatus,
        val version: Long,
    ) : CompanyCertificationManualPlan

    data object NoOp : CompanyCertificationManualPlan

    data object VersionConflict : CompanyCertificationManualPlan
}
