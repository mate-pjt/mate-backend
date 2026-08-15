package kr.co.mate.mate_api.adapter.out.persistence.adminaudit

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventPageQuery
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventPageReadModel
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventQueryPort
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditTargetType
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_AUDIT_EVENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 활성 공고 존재 확인과 해당 공고 audit bounded page 조회를 담당한다. */
@Repository
internal class AdminAuditEventQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : AdminAuditEventQueryPort {
    override fun existsActiveBidNotice(bidNoticeId: Long): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.eq(bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull),
        )

    override fun findPage(query: AdminAuditEventPageQuery): AdminAuditEventPageReadModel {
        val condition =
            ADMIN_AUDIT_EVENTS.TARGET_TYPE
                .eq(AdminAuditTargetType.BID_NOTICE.name)
                .and(ADMIN_AUDIT_EVENTS.TARGET_ID.eq(query.bidNoticeId))
        val totalElements =
            dsl
                .selectCount()
                .from(ADMIN_AUDIT_EVENTS)
                .where(condition)
                .fetchOne(0, Long::class.java)
                ?: auditConsistencyError("감사 event count가 없습니다.")
        val items =
            dsl
                .selectFrom(ADMIN_AUDIT_EVENTS)
                .where(condition)
                .orderBy(ADMIN_AUDIT_EVENTS.OCCURRED_AT.desc(), ADMIN_AUDIT_EVENTS.ID.desc())
                .limit(query.size)
                .offset(query.offset)
                .fetch()
                .map { it.toAdminAuditEventReadModel() }
        return AdminAuditEventPageReadModel(items, query.page, query.size, totalElements)
    }
}
