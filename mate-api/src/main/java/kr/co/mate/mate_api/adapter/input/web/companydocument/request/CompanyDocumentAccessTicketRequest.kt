package kr.co.mate.mate_api.adapter.input.web.companydocument.request

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentAccessPurpose

data class CompanyDocumentAccessTicketRequest(
    val purpose: CompanyDocumentAccessPurpose,
)
