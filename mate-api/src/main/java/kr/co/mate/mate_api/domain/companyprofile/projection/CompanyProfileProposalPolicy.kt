package kr.co.mate.mate_api.domain.companyprofile.projection

import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** proposal target key와 aggregate 상태를 개인정보 없이 결정하는 순수 정책이다. */
object CompanyProfileProposalPolicy {
    /** capability source key를 opaque SHA-256 target key로 만든다. */
    fun capabilityTargetKey(key: CompanyProfileCapabilityKey): String =
        sha256("capability:${key.displayIndustryId}:${key.normalizedSourceName}")

    /** certification type을 opaque SHA-256 target key로 만든다. */
    fun certificationTargetKey(typeName: String): String = sha256("certification:$typeName")

    /** 업종 membership과 representative 상태가 충돌하지 않는 target key를 만든다. */
    fun industryMembershipTargetKey(industryId: Long): String {
        require(industryId > 0L) { "Industry proposal target ID must be positive" }
        return sha256("industry-membership:$industryId")
    }

    /** 회사별 단일 representative-state proposal target key를 만든다. */
    fun industryRepresentativeTargetKey(): String = sha256("industry-representative-state")

    /** 회사 법적 기본정보 필드를 다른 proposal family와 충돌하지 않는 target key로 만든다. */
    fun basicInformationTargetKey(field: CompanyProfileBasicInformationField): String = sha256("basic-information:${field.name}")

    /** PENDING이 없을 때 PENDING 계열 aggregate 상태가 남지 않게 item 상태를 집계한다. */
    fun aggregateStatus(statuses: List<CompanyProfileProposalItemStatus>): CompanyProfileProposalStatus {
        require(statuses.isNotEmpty()) { "Proposal status requires at least one item" }
        return aggregateStatus(statuses.groupingBy { it }.eachCount())
    }

    /** DB가 bounded group count로 반환한 item 상태에서도 같은 aggregate 규칙을 적용한다. */
    fun aggregateStatus(statusCounts: Map<CompanyProfileProposalItemStatus, Int>): CompanyProfileProposalStatus {
        val totalCount = statusCounts.values.sum()
        require(totalCount > 0) { "Proposal status requires at least one item" }
        val pendingCount = statusCounts[CompanyProfileProposalItemStatus.PENDING] ?: 0
        val terminalCount = totalCount - pendingCount
        return when {
            pendingCount == totalCount -> CompanyProfileProposalStatus.PENDING
            pendingCount > 0 && terminalCount > 0 -> CompanyProfileProposalStatus.PARTIALLY_DECIDED
            statusCounts[CompanyProfileProposalItemStatus.SUPERSEDED] == totalCount -> CompanyProfileProposalStatus.SUPERSEDED
            else -> CompanyProfileProposalStatus.DECIDED
        }
    }

    private fun sha256(value: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
}
