package kr.co.mate.mate_api.domain.businessidentity

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import java.time.OffsetDateTime
import java.util.UUID

/** 회사 생성 전에도 하나의 사업자번호에 대한 인증 선점을 직렬화하는 상태다. */
enum class BusinessIdentityStatus {
    UNVERIFIED,
    VERIFIED,
}

/** 번호-only 연결과 문서 인증 회사가 공유하는 사업자 식별 aggregate다. */
class BusinessIdentity(
    val businessNumber: BusinessNumber,
    val status: BusinessIdentityStatus,
    val verifiedCompanyId: Long?,
    val verifiedDocumentVersionId: UUID?,
    val verifiedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    init {
        require(!updatedAt.isBefore(createdAt)) { "Business identity cannot be updated before creation" }
        when (status) {
            BusinessIdentityStatus.UNVERIFIED -> {
                require(verifiedCompanyId == null && verifiedDocumentVersionId == null && verifiedAt == null) {
                    "Unverified business identity cannot have verification evidence"
                }
            }

            BusinessIdentityStatus.VERIFIED -> {
                require(verifiedCompanyId != null && verifiedCompanyId > 0L) {
                    "Verified business identity requires a company"
                }
                require((verifiedDocumentVersionId == null) == (verifiedAt == null)) {
                    "Verified business identity document and timestamp must be present together"
                }
                require(verifiedAt == null || !verifiedAt.isBefore(createdAt)) {
                    "Business identity cannot be verified before creation"
                }
            }
        }
    }

    /** 사업자번호와 인증 근거를 진단 문자열에 노출하지 않는다. */
    override fun toString(): String =
        "BusinessIdentity(status=$status, verifiedCompanyId=$verifiedCompanyId, verificationEvidence=[REDACTED])"
}
