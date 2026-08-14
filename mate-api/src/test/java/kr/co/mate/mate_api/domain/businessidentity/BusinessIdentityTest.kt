package kr.co.mate.mate_api.domain.businessidentity

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BusinessIdentityTest {
    @Test
    fun `legacy backfill identity는 회사만 연결하고 문서 근거와 검증 시각을 비울 수 있다`() {
        assertThatCode {
            identity(
                status = BusinessIdentityStatus.VERIFIED,
                verifiedCompanyId = 10L,
            )
        }.doesNotThrowAnyException()
    }

    @Test
    fun `신규 verified identity의 문서 근거와 검증 시각은 함께 존재해야 한다`() {
        assertThatThrownBy {
            identity(
                status = BusinessIdentityStatus.VERIFIED,
                verifiedCompanyId = 10L,
                verifiedDocumentVersionId = UUID.randomUUID(),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatCode {
            identity(
                status = BusinessIdentityStatus.VERIFIED,
                verifiedCompanyId = 10L,
                verifiedDocumentVersionId = UUID.randomUUID(),
                verifiedAt = NOW,
            )
        }.doesNotThrowAnyException()
    }

    @Test
    fun `active connection은 number-only이고 cleared connection에는 종료 이유가 필요하다`() {
        assertThatThrownBy {
            connection(
                status = AccountBusinessConnectionStatus.ACTIVE,
                source = AccountBusinessConnectionSource.DOCUMENT_UPLOAD,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            connection(
                status = AccountBusinessConnectionStatus.CLEARED,
                clearedAt = NOW,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatCode {
            connection(
                status = AccountBusinessConnectionStatus.CLEARED,
                clearedAt = NOW,
                clearReason = AccountBusinessConnectionClearReason.USER_DISCONNECTED,
            )
        }.doesNotThrowAnyException()
    }

    @Test
    fun `connection lifecycle 시각은 DB timestamptz와 같이 같은 instant면 offset이 달라도 허용한다`() {
        assertThatCode {
            AccountBusinessConnection(
                id = UUID.randomUUID(),
                accountId = 1L,
                businessNumber = BUSINESS_NUMBER,
                status = AccountBusinessConnectionStatus.ACTIVE,
                source = AccountBusinessConnectionSource.NUMBER_ONLY,
                connectedAt = NOW,
                claimedAt = null,
                clearedAt = null,
                clearReason = null,
                createdAt = NOW.withOffsetSameInstant(ZoneOffset.UTC),
                updatedAt = NOW.withOffsetSameInstant(ZoneOffset.UTC),
            )
        }.doesNotThrowAnyException()
    }

    @Test
    fun `identity와 connection 진단 문자열에는 사업자번호와 문서 근거가 노출되지 않는다`() {
        val documentVersionId = UUID.randomUUID()
        val identity =
            identity(
                status = BusinessIdentityStatus.VERIFIED,
                verifiedCompanyId = 10L,
                verifiedDocumentVersionId = documentVersionId,
                verifiedAt = NOW,
            )
        val connection = connection(AccountBusinessConnectionStatus.ACTIVE)

        assertThat(identity.toString()).doesNotContain(BUSINESS_NUMBER.value, documentVersionId.toString())
        assertThat(connection.toString()).doesNotContain(BUSINESS_NUMBER.value)
    }

    @Test
    fun `identity와 connection은 역행 시각과 불완전한 lifecycle 근거를 거부한다`() {
        assertThatThrownBy {
            BusinessIdentity(BUSINESS_NUMBER, BusinessIdentityStatus.UNVERIFIED, null, null, null, NOW, NOW.minusSeconds(1))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            identity(status = BusinessIdentityStatus.VERIFIED, verifiedCompanyId = 0L)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            identity(
                status = BusinessIdentityStatus.VERIFIED,
                verifiedCompanyId = 10L,
                verifiedDocumentVersionId = UUID.randomUUID(),
                verifiedAt = NOW.minusSeconds(1),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            connection(AccountBusinessConnectionStatus.CLAIMED)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatCode {
            connection(AccountBusinessConnectionStatus.CLAIMED, claimedAt = NOW)
        }.doesNotThrowAnyException()
    }

    @Test
    fun `나라장터 업종 context는 공백을 정규화하고 잘못된 master 식별자를 거부한다`() {
        val context = AccountBusinessConnectionIndustryContext(10L, " 4991 ", " 금속창호공사업 ", NOW)

        assertThat(context.sourceIndustryCode).isEqualTo("4991")
        assertThat(context.sourceIndustryName).isEqualTo("금속창호공사업")
        assertThatThrownBy { AccountBusinessConnectionIndustryContext(0L, "4991", null, NOW) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { AccountBusinessConnectionIndustryContext(10L, " ", null, NOW) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun identity(
        status: BusinessIdentityStatus,
        verifiedCompanyId: Long? = null,
        verifiedDocumentVersionId: UUID? = null,
        verifiedAt: OffsetDateTime? = null,
    ): BusinessIdentity =
        BusinessIdentity(
            businessNumber = BUSINESS_NUMBER,
            status = status,
            verifiedCompanyId = verifiedCompanyId,
            verifiedDocumentVersionId = verifiedDocumentVersionId,
            verifiedAt = verifiedAt,
            createdAt = NOW,
            updatedAt = NOW,
        )

    private fun connection(
        status: AccountBusinessConnectionStatus,
        source: AccountBusinessConnectionSource = AccountBusinessConnectionSource.NUMBER_ONLY,
        claimedAt: OffsetDateTime? = null,
        clearedAt: OffsetDateTime? = null,
        clearReason: AccountBusinessConnectionClearReason? = null,
    ): AccountBusinessConnection =
        AccountBusinessConnection(
            id = UUID.randomUUID(),
            accountId = 1L,
            businessNumber = BUSINESS_NUMBER,
            status = status,
            source = source,
            connectedAt = NOW,
            claimedAt = claimedAt,
            clearedAt = clearedAt,
            clearReason = clearReason,
            createdAt = NOW,
            updatedAt = claimedAt ?: clearedAt ?: NOW,
        )

    private companion object {
        val BUSINESS_NUMBER: BusinessNumber = BusinessNumber.of("1234567891")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T09:00:00+09:00")
    }
}
