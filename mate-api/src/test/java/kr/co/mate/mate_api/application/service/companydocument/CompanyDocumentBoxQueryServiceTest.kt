package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxPageQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxItemReadModel
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxPageReadModel
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxPageReadQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxQueryPort
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.RecordingCompanyAuthorization
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.OffsetDateTime
import java.util.UUID

class CompanyDocumentBoxQueryServiceTest {
    @Test
    fun `문서 관리 권한을 확인한 뒤 page read model을 공개 결과로 바꾼다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID)
        val port = RecordingPort(CompanyDocumentBoxPageReadModel(listOf(item()), 21L))
        val result = CompanyDocumentBoxQueryService(authorization, port).findPage(query())

        assertThat(authorization.calls.single().permission)
            .isEqualTo(CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE)
        assertThat(port.queries).containsExactly(CompanyDocumentBoxPageReadQuery(COMPANY_ID, 1, 20))
        assertThat(result.totalElements).isEqualTo(21L)
        assertThat(result.totalPages).isEqualTo(2)
        assertThat(result.content.single().status).isEqualTo(CompanyDocumentVersionStatus.VERIFIED)
        assertThat(result.content.single().current).isTrue()
    }

    @Test
    fun `다른 회사 경로는 persistence 조회 전에 권한 오류로 거부한다`() {
        val port = RecordingPort(CompanyDocumentBoxPageReadModel(emptyList(), 0L))
        val service = CompanyDocumentBoxQueryService(RecordingCompanyAuthorization(COMPANY_ID + 1), port)

        assertThrows<MateException> { service.findPage(query()) }

        assertThat(port.queries).isEmpty()
    }

    @Test
    fun `잘못된 page size와 offset overflow는 권한 확인 전에 400 입력 오류다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID)
        val port = RecordingPort(CompanyDocumentBoxPageReadModel(emptyList(), 0L))
        val service = CompanyDocumentBoxQueryService(authorization, port)

        listOf(
            query(page = -1),
            query(size = 0),
            query(size = 101),
            query(page = Int.MAX_VALUE, size = 100),
        ).forEach { invalid ->
            val error = assertThrows<MateException> { service.findPage(invalid) }
            assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThat(authorization.calls).isEmpty()
        assertThat(port.queries).isEmpty()
    }

    private fun query(
        page: Int = 1,
        size: Int = 20,
    ) = CompanyDocumentBoxPageQuery(ACCOUNT_ID, COMPANY_ID, page, size)

    private class RecordingPort(
        private val result: CompanyDocumentBoxPageReadModel,
    ) : CompanyDocumentBoxQueryPort {
        val queries = mutableListOf<CompanyDocumentBoxPageReadQuery>()

        override fun findPage(query: CompanyDocumentBoxPageReadQuery): CompanyDocumentBoxPageReadModel {
            queries += query
            return result
        }
    }

    private fun item() =
        CompanyDocumentBoxItemReadModel(
            documentId = DOCUMENT_ID,
            documentType = CompanyDocumentType.BUSINESS_REGISTRATION,
            versionId = VERSION_ID,
            versionNumber = 2,
            status = CompanyDocumentVersionStatus.VERIFIED,
            filename = "사업자등록증명.pdf",
            contentType = "application/pdf",
            sizeBytes = 1024L,
            pageCount = 1,
            uploaderDisplayName = "홍길동",
            uploadedAt = NOW.minusMinutes(1),
            modifiedAt = NOW,
            current = true,
        )

    private companion object {
        const val ACCOUNT_ID = 7L
        const val COMPANY_ID = 9L
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000160")
        val VERSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000160")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-28T15:00:00+09:00")
    }
}
