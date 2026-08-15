package kr.co.mate.mate_api.application.port.out.adminaudit

data class AdminAuditEventPageQuery(
    val bidNoticeId: Long,
    val page: Int,
    val size: Int,
) {
    val offset: Int = Math.multiplyExact(page, size)
}

interface AdminAuditEventQueryPort {
    fun existsActiveBidNotice(bidNoticeId: Long): Boolean

    fun findPage(query: AdminAuditEventPageQuery): AdminAuditEventPageReadModel
}
