package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandKeyConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandRecord
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeOperation
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUEST_COMMANDS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** 회사·실행 계정·UUID unique 제약으로 명령 결과를 한 번만 보존한다. */
@Repository
class CompanyMembershipChangeCommandPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyMembershipChangeCommandPort {
    private val commands = COMPANY_MEMBERSHIP_CHANGE_REQUEST_COMMANDS

    override fun find(
        companyId: Long,
        actorAccountId: Long,
        requestKey: UUID,
    ): CompanyMembershipChangeCommandRecord? =
        dsl
            .selectFrom(commands)
            .where(
                commands.COMPANY_ID
                    .eq(companyId)
                    .and(commands.ACTOR_ACCOUNT_ID.eq(actorAccountId))
                    .and(commands.REQUEST_KEY.eq(requestKey)),
            ).fetchOne()
            ?.let { row ->
                CompanyMembershipChangeCommandRecord(
                    requireNotNull(row.companyId),
                    requireNotNull(row.actorAccountId),
                    CompanyMembershipChangeOperation.valueOf(requireNotNull(row.operation)),
                    requireNotNull(row.requestKey),
                    requireNotNull(row.fingerprint),
                    requireNotNull(row.requestId),
                    CompanyMembershipChangeRequestStatus.valueOf(requireNotNull(row.resultStatus)),
                    requireNotNull(row.resultRequestVersion),
                    row.appliedMembershipVersion,
                    requireNotNull(row.processedAt),
                )
            }

    override fun insert(command: CompanyMembershipChangeCommandRecord) {
        membershipChangeWrite("uq_cmcr_command_key", { CompanyMembershipChangeCommandKeyConflictException() }) {
            dsl
                .insertInto(commands)
                .set(commands.COMPANY_ID, command.companyId)
                .set(commands.ACTOR_ACCOUNT_ID, command.actorAccountId)
                .set(commands.OPERATION, command.operation.name)
                .set(commands.REQUEST_KEY, command.requestKey)
                .set(commands.FINGERPRINT, command.fingerprint)
                .set(commands.REQUEST_ID, command.requestId)
                .set(commands.RESULT_STATUS, command.resultStatus.name)
                .set(commands.RESULT_REQUEST_VERSION, command.resultRequestVersion)
                .set(commands.APPLIED_MEMBERSHIP_VERSION, command.appliedMembershipVersion)
                .set(commands.PROCESSED_AT, command.processedAt)
                .execute()
        }
    }
}
