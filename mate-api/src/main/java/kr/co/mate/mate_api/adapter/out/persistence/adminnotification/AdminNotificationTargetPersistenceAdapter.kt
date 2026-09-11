package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationAccountPageReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationAccountReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationCompanyPageReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationCompanyReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationSearchKind
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationSearchReadQuery
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTargetEstimateReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTargetQueryPort
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import org.springframework.stereotype.Repository

/** 실제 회사/활성 계정을 관리자 선택 필드로만 읽는다. 계정 명단을 JVM에 무제한 적재하지 않는다. */
@Repository
class AdminNotificationTargetPersistenceAdapter(
    private val sql: AdminNotificationSqlExecutor,
) : AdminNotificationTargetQueryPort {
    override fun companies(
        query: AdminNotificationSearchReadQuery,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationCompanyPageReadModel {
        val condition =
            if (query.kind ==
                AdminNotificationSearchKind.BUSINESS_NUMBER
            ) {
                "business_number = ?"
            } else {
                "lower(company_name) LIKE ? ESCAPE '!'"
            }
        val value = if (query.kind == AdminNotificationSearchKind.BUSINESS_NUMBER) query.value else containsPattern(query.value)
        val rows =
            sql
                .fetch(
                    budget,
                    "SELECT id, company_name, business_number, verification_status FROM companies WHERE deleted_at IS NULL AND $condition ORDER BY id LIMIT ? OFFSET ?",
                    value,
                    query.size,
                    query.offset,
                ).map { row ->
                    AdminNotificationCompanyReadModel(
                        requireNotNull(row.get("id", Long::class.java)),
                        requireNotNull(row.get("company_name", String::class.java)),
                        requireNotNull(row.get("business_number", String::class.java)),
                        requireNotNull(row.get("verification_status", String::class.java)),
                    )
                }
        val total =
            requireNotNull(
                sql
                    .fetch(budget, "SELECT count(*) AS total FROM companies WHERE deleted_at IS NULL AND $condition", value)
                    .single()
                    .get("total", Long::class.java),
            )
        return AdminNotificationCompanyPageReadModel(rows, total)
    }

    override fun accounts(
        query: AdminNotificationSearchReadQuery,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationAccountPageReadModel {
        val condition = if (query.kind == AdminNotificationSearchKind.EMAIL) "lower(email) = ?" else "lower(name) LIKE ? ESCAPE '!'"
        val value = if (query.kind == AdminNotificationSearchKind.EMAIL) query.value else containsPattern(query.value)
        val rows =
            sql
                .fetch(
                    budget,
                    "SELECT id, name, email FROM accounts WHERE status = 'ACTIVE' AND deleted_at IS NULL AND $condition ORDER BY id LIMIT ? OFFSET ?",
                    value,
                    query.size,
                    query.offset,
                ).map { row ->
                    AdminNotificationAccountReadModel(
                        requireNotNull(row.get("id", Long::class.java)),
                        row.get("name", String::class.java),
                        requireNotNull(row.get("email", String::class.java)),
                    )
                }
        val total =
            requireNotNull(
                sql
                    .fetch(
                        budget,
                        "SELECT count(*) AS total FROM accounts WHERE status = 'ACTIVE' AND deleted_at IS NULL AND $condition",
                        value,
                    ).single()
                    .get("total", Long::class.java),
            )
        return AdminNotificationAccountPageReadModel(rows, total)
    }

    /** EXISTS로 소속 행 중복을 계정 수에 더하지 않고 회사 존재와 구성원 집계를 한 SQL 상태에서 읽는다. */
    override fun estimate(
        target: AdminNotificationTarget,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationTargetEstimateReadModel? {
        val rows =
            when (target.type) {
                AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS ->
                    sql.fetch(
                        budget,
                        "SELECT '전체 활성 사용자' AS summary, count(*) AS total FROM accounts WHERE status = 'ACTIVE' AND deleted_at IS NULL",
                    )
                AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS ->
                    sql.fetch(
                        budget,
                        """
                        SELECT c.company_name AS summary,
                            (SELECT count(*) FROM accounts a WHERE a.status = 'ACTIVE' AND a.deleted_at IS NULL
                                AND EXISTS (SELECT 1 FROM company_memberships m
                                    WHERE m.account_id = a.id AND m.company_id = c.id AND m.status = 'ACTIVE')) AS total
                        FROM companies c WHERE c.id = ? AND c.deleted_at IS NULL
                        """.trimIndent(),
                        target.companyId,
                    )
                AdminNotificationTargetType.ACCOUNT ->
                    sql.fetch(
                        budget,
                        "SELECT coalesce(name, email) AS summary, 1::bigint AS total FROM accounts WHERE id = ? AND status = 'ACTIVE' AND deleted_at IS NULL",
                        target.accountId,
                    )
            }
        return rows.firstOrNull()?.let {
            AdminNotificationTargetEstimateReadModel(
                requireNotNull(it.get("summary", String::class.java)),
                requireNotNull(it.get("total", Long::class.java)),
            )
        }
    }

    /** 검색어의 !/%/_를 문자 자체로 찾아 LIKE 패턴으로 해석되지 않게 한다. 값은 별도로 bind한다. */
    private fun containsPattern(value: String): String = "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
}
