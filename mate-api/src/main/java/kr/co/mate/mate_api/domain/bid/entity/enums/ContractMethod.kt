package kr.co.mate.mate_api.domain.bid.entity.enums

enum class ContractMethod(
    val description: String,
) {
    GENERAL("일반경쟁"),
    LIMITED("제한경쟁"),
    NOMINATION("지명경쟁"),
    PRIVATE("수의계약"),
    NEGOTIATED("협상계약"),
}
