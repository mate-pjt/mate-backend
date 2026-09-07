package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailSettingPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailSettingReadModel
import kr.co.mate.mate_api.application.port.out.matchedbidemail.SaveMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_MATCHED_BID_EMAIL_SETTINGS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 계정 PK와 값이 달라진 행만 갱신하는 jOOQ SQL로 수신 설정을 저장한다. */
@Repository
class MatchedBidEmailSettingPersistenceAdapter(
    private val dsl: DSLContext,
) : MatchedBidEmailSettingPort {
    override fun findByAccountId(accountId: Long): MatchedBidEmailSettingReadModel? =
        dsl
            .selectFrom(ACCOUNT_MATCHED_BID_EMAIL_SETTINGS)
            .where(ACCOUNT_MATCHED_BID_EMAIL_SETTINGS.ACCOUNT_ID.eq(accountId))
            .fetchOne { row ->
                MatchedBidEmailSettingReadModel(
                    requireNotNull(row.accountId),
                    requireNotNull(row.enabled),
                    requireNotNull(row.createdAt),
                    requireNotNull(row.updatedAt),
                )
            }

    override fun save(command: SaveMatchedBidEmailSettingCommand) {
        val table = ACCOUNT_MATCHED_BID_EMAIL_SETTINGS
        // OFF는 UPDATE만 사용해 행 부재를 유지하고, 두 경로 모두 같은 값의 updated_at을 건드리지 않는다.
        if (!command.enabled) {
            dsl
                .update(table)
                .set(table.ENABLED, false)
                .set(table.UPDATED_AT, command.now)
                .where(table.ACCOUNT_ID.eq(command.accountId))
                .and(table.ENABLED.isTrue)
                .execute()
            return
        }
        dsl
            .insertInto(table)
            .set(table.ACCOUNT_ID, command.accountId)
            .set(table.ENABLED, true)
            .set(table.CREATED_AT, command.now)
            .set(table.UPDATED_AT, command.now)
            .onConflict(table.ACCOUNT_ID)
            .doUpdate()
            .set(table.ENABLED, true)
            .set(table.UPDATED_AT, command.now)
            .where(table.ENABLED.isFalse)
            .execute()
    }
}
