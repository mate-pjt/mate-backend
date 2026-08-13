package kr.co.mate.mate_api.domain.businessidentity

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import java.time.OffsetDateTime
import java.util.UUID

/** Account의 회사 미인증 연결 또는 인증 claim 이력 상태다. */
enum class AccountBusinessConnectionStatus {
    ACTIVE,
    CLAIMED,
    CLEARED,
}

/** 사업자번호 연결이 사용자 입력과 문서 인증 중 어디에서 시작됐는지 나타낸다. */
enum class AccountBusinessConnectionSource {
    NUMBER_ONLY,
    DOCUMENT_UPLOAD,
}

/** 미인증 연결이 종료된 이유이며 Account나 개인 설정 삭제를 의미하지 않는다. */
enum class AccountBusinessConnectionClearReason {
    USER_DISCONNECTED,
    COMPANY_VERIFIED_BY_OTHER_ACCOUNT,
}

/** Account와 사업자 identity 사이의 수명주기를 회사 membership과 분리해 보존한다. */
class AccountBusinessConnection(
    val id: UUID,
    val accountId: Long,
    val businessNumber: BusinessNumber,
    val status: AccountBusinessConnectionStatus,
    val source: AccountBusinessConnectionSource,
    val connectedAt: OffsetDateTime,
    val claimedAt: OffsetDateTime?,
    val clearedAt: OffsetDateTime?,
    val clearReason: AccountBusinessConnectionClearReason?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    init {
        require(accountId > 0L) { "Business connection account ID must be positive" }
        require(connectedAt.isEqual(createdAt)) { "Business connection creation time must equal connected time" }
        require(!updatedAt.isBefore(createdAt)) { "Business connection cannot be updated before creation" }
        when (status) {
            AccountBusinessConnectionStatus.ACTIVE -> {
                require(source == AccountBusinessConnectionSource.NUMBER_ONLY) {
                    "Only number-only connections can remain active"
                }
                require(
                    claimedAt == null &&
                        clearedAt == null &&
                        clearReason == null &&
                        updatedAt.isEqual(connectedAt),
                ) {
                    "Active business connection cannot have terminal evidence"
                }
            }

            AccountBusinessConnectionStatus.CLAIMED -> {
                val effectiveClaimedAt = claimedAt
                require(effectiveClaimedAt != null && !effectiveClaimedAt.isBefore(connectedAt)) {
                    "Claimed business connection requires a valid claim time"
                }
                require(clearedAt == null && clearReason == null && updatedAt.isEqual(effectiveClaimedAt)) {
                    "Claimed business connection cannot have clear evidence"
                }
            }

            AccountBusinessConnectionStatus.CLEARED -> {
                require(source == AccountBusinessConnectionSource.NUMBER_ONLY) {
                    "Only number-only connections can be cleared"
                }
                val effectiveClearedAt = clearedAt
                require(claimedAt == null && effectiveClearedAt != null && !effectiveClearedAt.isBefore(connectedAt)) {
                    "Cleared business connection requires a valid clear time"
                }
                require(clearReason != null && updatedAt.isEqual(effectiveClearedAt)) {
                    "Cleared business connection requires a reason"
                }
            }
        }
    }

    /** 사업자번호를 포함하지 않는 안전한 진단 문자열만 반환한다. */
    override fun toString(): String = "AccountBusinessConnection(id=$id, accountId=$accountId, status=$status, source=$source)"
}
