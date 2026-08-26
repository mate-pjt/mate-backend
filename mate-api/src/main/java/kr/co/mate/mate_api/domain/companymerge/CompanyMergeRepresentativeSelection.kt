package kr.co.mate.mate_api.domain.companymerge

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** 선택한 원본 회사 구성원 ID를 정렬해 대표자 승인 때와 최종 처리 때 선택한 사람이 같은지 비교할 요약값을 만든다. */
class CompanyMergeRepresentativeSelection private constructor(
    val membershipIds: Set<Long>,
) {
    val comparisonHash: String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(membershipIds.sorted().joinToString(",").toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun approvalMatches(
        currentRevision: Long,
        approvedRevision: Long?,
        approvedSelectionHash: String?,
    ): Boolean =
        membershipIds.isNotEmpty() &&
            approvedRevision == currentRevision &&
            approvedSelectionHash == comparisonHash

    companion object {
        fun from(membershipIds: Collection<Long>): CompanyMergeRepresentativeSelection =
            CompanyMergeRepresentativeSelection(membershipIds.toSet())

        /** 같은 회사의 기존 대표자 유지는 빼고, 실제로 새 대표자가 되는 구성원만 승인 대상으로 고른다. */
        fun requiringApproval(
            caseType: CompanyMergeCaseType,
            decisions: Collection<CompanyMergeRepresentativeDecision>,
        ): CompanyMergeRepresentativeSelection =
            from(
                decisions
                    .filter { it.approved && it.targetRepresentative }
                    .filterNot {
                        caseType == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW &&
                            it.sourcePositionType == CompanyPositionType.REPRESENTATIVE
                    }.map { it.sourceMembershipId },
            )
    }
}

data class CompanyMergeRepresentativeDecision(
    val sourceMembershipId: Long,
    val sourcePositionType: CompanyPositionType,
    val approved: Boolean,
    val targetRepresentative: Boolean,
)
