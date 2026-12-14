package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxItemResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxPageQuery
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxPageResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxItemReadModel
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxPageReadQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxQueryPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 회사 문서 관리 권한을 확인한 뒤 회사 서류함의 안전한 page 결과를 제공한다. */
@Service
@Transactional(readOnly = true)
class CompanyDocumentBoxQueryService(
    private val authorization: CompanyAuthorizationUseCase,
    private val queries: CompanyDocumentBoxQueryPort,
) : CompanyDocumentBoxQueryUseCase {
    /** page 범위를 검증하고 회사 서류 관리 권한을 확인한 뒤 문서 page를 반환한다. */
    override fun findPage(query: CompanyDocumentBoxPageQuery): CompanyDocumentBoxPageResult {
        validate(query)

        // 문서 조회 전에 현재 회사의 활성 구성원과 서류 관리 leaf 권한을 함께 확인한다.
        authorization.requirePermission(
            query.actorAccountId,
            query.companyId,
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
        )

        // 권한이 확인된 회사 ID만 persistence에 전달해 다른 회사 문서가 섞일 여지를 차단한다.
        val page = queries.findPage(CompanyDocumentBoxPageReadQuery(query.companyId, query.page, query.size))
        return CompanyDocumentBoxPageResult(
            content = page.content.map { it.toResult() },
            page = query.page,
            size = query.size,
            totalElements = page.totalElements,
        )
    }

    /** DB offset으로 안전하게 바꿀 수 있는 page와 허용된 size인지 확인한다. */
    private fun validate(query: CompanyDocumentBoxPageQuery) {
        val offset = query.page.toLong() * query.size
        if (query.companyId <= 0L || query.page < 0 || query.size !in 1..100 || offset > Int.MAX_VALUE) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
    }

    private fun CompanyDocumentBoxItemReadModel.toResult() =
        CompanyDocumentBoxItemResult(
            documentId,
            documentType,
            versionId,
            versionNumber,
            status,
            filename,
            contentType,
            sizeBytes,
            pageCount,
            uploaderDisplayName,
            uploadedAt,
            modifiedAt,
            current,
            verificationEvidence,
        )
}
