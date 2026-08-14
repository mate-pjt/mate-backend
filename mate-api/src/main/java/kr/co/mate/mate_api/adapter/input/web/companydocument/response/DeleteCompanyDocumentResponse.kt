package kr.co.mate.mate_api.adapter.input.web.companydocument.response

import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentResult
import java.time.OffsetDateTime

data class DeleteCompanyDocumentResponse(
    val deletedAt: OffsetDateTime,
    val purgeAt: OffsetDateTime,
)

fun DeleteCompanyDocumentResult.toResponse() = DeleteCompanyDocumentResponse(deletedAt, purgeAt)
