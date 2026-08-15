package kr.co.mate.mate_api.domain.companyprofile.industry

import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import java.time.OffsetDateTime
import java.util.UUID

/** 나라장터 등록업종 한 row의 자동 해석 가능 여부다. */
enum class CompanyIndustryResolutionStatus {
    RESOLVED,
    AMBIGUOUS,
    UNMAPPED,
}

/** fenced 저장 전에도 raw 값과 해석 결과를 잃지 않는 bounded 업종 관측 후보다. */
data class CompanyIndustryObservationCandidate(
    val registrationOrder: Int,
    val rawCode: String,
    val rawName: String?,
    val representative: Boolean,
    val normalizedSourceName: String?,
    val resolutionStatus: CompanyIndustryResolutionStatus,
    val resolutionKind: IndustryReferenceMatchMethod?,
    val matchedIndustryId: Long?,
    val mappingId: Long?,
) {
    init {
        require(registrationOrder in 1..2000) { "Industry observation order must be bounded" }
        require(rawCode.matches(CODE)) { "Industry observation code must contain four digits" }
        require(rawName == null || (rawName.isNotBlank() && rawName.length <= 200)) { "Invalid industry observation name" }
        require(normalizedSourceName == null || (normalizedSourceName.isNotBlank() && normalizedSourceName.length <= 200)) {
            "Invalid normalized industry name"
        }
        require(
            (
                resolutionStatus == CompanyIndustryResolutionStatus.RESOLVED &&
                    resolutionKind in CURRENT_MATCH_METHODS &&
                    matchedIndustryId != null &&
                    mappingId == null
            ) ||
                (
                    resolutionStatus != CompanyIndustryResolutionStatus.RESOLVED &&
                        resolutionKind == null &&
                        matchedIndustryId == null &&
                        mappingId == null
                ),
        ) { "NARA industry resolution shape is invalid" }
    }

    override fun toString(): String =
        "CompanyIndustryObservationCandidate(registrationOrder=$registrationOrder, raw=[REDACTED], " +
            "representative=$representative, resolutionStatus=$resolutionStatus, matchedIndustryId=$matchedIndustryId)"

    private companion object {
        val CODE = Regex("^[0-9]{4}$")
        val CURRENT_MATCH_METHODS = setOf(IndustryReferenceMatchMethod.CURRENT_CODE, IndustryReferenceMatchMethod.CURRENT_NAME)
    }
}

/** append-only 저장 뒤 proposal/provenance가 참조하는 업종 관측이다. */
data class CompanyIndustryObservation(
    val id: Long,
    val runId: UUID,
    val stepId: UUID,
    val candidate: CompanyIndustryObservationCandidate,
    val observedAt: OffsetDateTime,
) {
    init {
        require(id > 0L) { "Industry observation ID must be positive" }
    }

    override fun toString(): String =
        "CompanyIndustryObservation(id=$id, runId=$runId, stepId=$stepId, " +
            "registrationOrder=${candidate.registrationOrder}, values=[REDACTED])"
}
