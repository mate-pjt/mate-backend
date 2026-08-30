package kr.co.mate.mate_api.domain.companyprofile.projection

import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** 회사 profile 확정값이 만들어진 승인 경로다. */
enum class CompanyProfileValueSource {
    AUTO_INITIAL,
    ADMIN_ACCEPTED_EXTERNAL,
    ADMIN_MANUAL,
}

/** 회사 profile에 확정 저장하는 기업 인증의 삼상 값이다. */
enum class CompanyProfileCertificationStatus {
    YES,
    NO,
    UNKNOWN,
}

/** 확정값과 관측 후보의 항목별 변경 종류다. */
enum class CompanyProfileChangeAction {
    ADD,
    UPDATE,
    REMOVE,
}

/** 변경 제안 항목이 가리키는 typed 확정값 영역이다. */
enum class CompanyProfileProposalFieldType {
    CAPABILITY_AMOUNT,
    PUBLIC_CERTIFICATION,
    INDUSTRY,
}

/** 회사 profile 변경 제안 항목의 독립 결정 상태다. */
enum class CompanyProfileProposalItemStatus {
    PENDING,
    ACCEPTED,
    REJECTED,
    SUPERSEDED,
    INVALIDATED,
}

/** 번호 정정으로 더는 결정할 수 없는 제안 항목의 종료 사유다. */
enum class CompanyProfileProposalInvalidationReason {
    BUSINESS_NUMBER_CORRECTED,
}

/** 제안 항목 상태에서 파생되는 제안 묶음 상태다. */
enum class CompanyProfileProposalStatus {
    PENDING,
    PARTIALLY_DECIDED,
    DECIDED,
    SUPERSEDED,
    INVALIDATED,
}

/** capability entry의 안정적인 회사·현재 업종·원문 업종 key다. */
data class CompanyProfileCapabilityKey(
    val displayIndustryId: Long,
    val normalizedSourceName: String,
) {
    init {
        require(displayIndustryId > 0L) { "Capability display industry ID must be positive" }
        require(normalizedSourceName.isNotBlank()) { "Capability normalized source name must not be blank" }
    }

    override fun toString(): String = "CompanyProfileCapabilityKey(displayIndustryId=$displayIndustryId, normalizedSourceName=[REDACTED])"
}

/** PROCESSED report observation에서 만든 capability 확정 후보다. */
data class CompanyProfileCapabilityCandidate(
    val key: CompanyProfileCapabilityKey,
    val assessmentSubjectName: String,
    val amountKrw: BigDecimal,
    val representativeLicense: Boolean?,
    val snapshotId: UUID,
    val observationId: Long,
    val snapshotDate: LocalDate,
) {
    init {
        require(assessmentSubjectName.isNotBlank()) { "Capability assessment subject must not be blank" }
        require(amountKrw.signum() >= 0) { "Capability amount must not be negative" }
        require(observationId > 0L) { "Capability observation ID must be positive" }
    }

    override fun toString(): String =
        "CompanyProfileCapabilityCandidate(key=$key, snapshotId=$snapshotId, observationId=$observationId, value=[REDACTED])"
}

/** capability aggregate의 active 상태와 열린 version을 포함한 typed 비교 모델이다. */
data class CompanyProfileCapabilityCurrent(
    val id: UUID,
    val key: CompanyProfileCapabilityKey,
    val assessmentSubjectName: String,
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
    val valueSource: CompanyProfileValueSource,
    val version: Long,
    val openHistoryId: Long,
    val isActive: Boolean = true,
) {
    init {
        require(amountKrw.signum() >= 0) { "Current capability amount must not be negative" }
        require(version > 0L) { "Current capability version must be positive" }
        require(openHistoryId > 0L) { "Current capability history ID must be positive" }
    }

    override fun toString(): String =
        "CompanyProfileCapabilityCurrent(id=$id, key=$key, version=$version, isActive=$isActive, value=[REDACTED])"
}

/** PROCESSED report company의 certification 확정 후보다. */
data class CompanyProfileCertificationCandidate(
    val type: ProcurementCompanyCertificationType,
    val status: CompanyProfileCertificationStatus,
    val snapshotId: UUID,
    val observationId: Long,
    val snapshotDate: LocalDate,
) {
    init {
        require(observationId > 0L) { "Certification observation ID must be positive" }
    }

    override fun toString(): String =
        "CompanyProfileCertificationCandidate(type=$type, snapshotId=$snapshotId, observationId=$observationId, value=[REDACTED])"
}

/** certification aggregate의 active 상태와 열린 version을 포함한 typed 비교 모델이다. */
data class CompanyProfileCertificationCurrent(
    val id: UUID,
    val type: ProcurementCompanyCertificationType,
    val status: CompanyProfileCertificationStatus,
    val valueSource: CompanyProfileValueSource,
    val version: Long,
    val openHistoryId: Long,
    val isActive: Boolean = true,
) {
    init {
        require(version > 0L) { "Current certification version must be positive" }
        require(openHistoryId > 0L) { "Current certification history ID must be positive" }
    }

    override fun toString(): String =
        "CompanyProfileCertificationCurrent(id=$id, type=$type, version=$version, isActive=$isActive, value=[REDACTED])"
}

/** representative 표시가 확정 한 건인지, 없음인지, 결정 불가인지 나타낸다. */
enum class CompanyProfileRepresentativeDisplayStatus {
    SELECTED,
    NONE,
    UNDETERMINED,
}

/** capability 목록에서 파생한 representative 표시 결과다. */
data class CompanyProfileRepresentativeDisplay(
    val status: CompanyProfileRepresentativeDisplayStatus,
    val selectedEntryId: UUID?,
)

/** representative 표시 정책에 필요한 확정 capability의 최소 조회 값이다. */
data class CompanyProfileRepresentativeValue(
    val id: UUID,
    val representativeLicense: Boolean?,
    val isActive: Boolean,
)

/** persisted 선택 상태 없이 active capability의 tri-state 값만으로 representative를 파생한다. */
object CompanyProfileRepresentativeDisplayPolicy {
    /** TRUE가 정확히 한 건일 때만 선택하고 NULL 또는 복수 TRUE는 결정 불가로 남긴다. */
    fun derive(entries: List<CompanyProfileCapabilityCurrent>): CompanyProfileRepresentativeDisplay =
        deriveValues(
            entries.map {
                CompanyProfileRepresentativeValue(
                    id = it.id,
                    representativeLicense = it.representativeLicense,
                    isActive = it.isActive,
                )
            },
        )

    /** 쓰기 aggregate를 만들지 않고도 동일한 representative 표시 규칙을 조회 결과에 적용한다. */
    fun deriveValues(entries: List<CompanyProfileRepresentativeValue>): CompanyProfileRepresentativeDisplay {
        val activeEntries = entries.filter(CompanyProfileRepresentativeValue::isActive)
        val selected = activeEntries.filter { it.representativeLicense == true }
        return when {
            selected.size == 1 ->
                CompanyProfileRepresentativeDisplay(
                    CompanyProfileRepresentativeDisplayStatus.SELECTED,
                    selected.single().id,
                )

            selected.size > 1 || activeEntries.any { it.representativeLicense == null } ->
                CompanyProfileRepresentativeDisplay(CompanyProfileRepresentativeDisplayStatus.UNDETERMINED, null)

            else -> CompanyProfileRepresentativeDisplay(CompanyProfileRepresentativeDisplayStatus.NONE, null)
        }
    }
}
