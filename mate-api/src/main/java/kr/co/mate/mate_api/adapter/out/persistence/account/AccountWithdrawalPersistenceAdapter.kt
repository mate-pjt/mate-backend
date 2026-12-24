package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.application.port.out.account.AccountWithdrawalPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeInvalidationReason
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BID_NOTICE_ALERTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BID_NOTICE_FILTERS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_LOGIN_SESSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_MATCHED_BID_EMAIL_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_MATCHED_BID_EMAIL_SETTINGS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATION_EMAIL_SETTINGS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATION_SETTINGS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_SOCIAL_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_NOTIFICATION_DISPATCHES
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.MATCHED_BID_EMAIL_ATTEMPTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES
import kr.co.mate.mate_api.generated.jooq.tables.references.OAUTH_AUTHORIZATION_TRANSACTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.SOCIAL_SIGNUP_TRANSACTIONS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.SQLException
import java.time.OffsetDateTime
import java.util.UUID

/** 회사와 계정의 이력 참조는 남기고 현재 권한과 개인 자료만 정리한다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class AccountWithdrawalPersistenceAdapter(
    private val dsl: DSLContext,
) : AccountWithdrawalPort {
    override fun deleteLoginAttempts(accountId: Long) {
        val oauth = OAUTH_AUTHORIZATION_TRANSACTIONS
        dsl.deleteFrom(oauth).where(oauth.AUTHENTICATED_ACCOUNT_ID.eq(accountId)).execute()
    }

    override fun hasLoginAttempts(accountId: Long): Boolean =
        dsl.fetchExists(OAUTH_AUTHORIZATION_TRANSACTIONS, OAUTH_AUTHORIZATION_TRANSACTIONS.AUTHENTICATED_ACCOUNT_ID.eq(accountId))

    override fun databaseNow(): OffsetDateTime {
        val current = DSL.field("clock_timestamp()", OffsetDateTime::class.java)
        return requireNotNull(dsl.select(current).fetchOne(current))
    }

    override fun lockBusinessIdentity(companyId: Long) {
        val identities = BUSINESS_IDENTITIES
        dsl
            .select(identities.BUSINESS_NUMBER)
            .from(identities)
            .where(identities.VERIFIED_COMPANY_ID.eq(companyId).or(identities.UNVERIFIED_COMPANY_ID.eq(companyId)))
            .forUpdate()
            .fetch()
    }

    override fun hasOtherMembers(
        companyId: Long,
        accountId: Long,
    ): Boolean =
        dsl.fetchExists(
            COMPANY_MEMBERSHIPS,
            COMPANY_MEMBERSHIPS.COMPANY_ID
                .eq(companyId)
                .and(COMPANY_MEMBERSHIPS.ACCOUNT_ID.ne(accountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name)),
        )

    override fun isMembershipLocked(
        companyId: Long,
        membershipId: Long,
        lastMember: Boolean,
    ): Boolean {
        // 다른 회사와 합치는 원본 소속과 최초 인증자는 심사에 필요하다. 대상 회사의 다른 팀원과 같은 회사에서 검토받는 구성원은 막지 않는다.
        val cases = COMPANY_MERGE_CASES
        val mergingSource = cases.SOURCE_COMPANY_ID.eq(companyId).and(cases.TYPE.eq(CompanyMergeCaseType.CROSS_COMPANY.name))
        val affected = mergingSource.or(cases.INITIATOR_MEMBERSHIP_ID.eq(membershipId))
        val scope = if (lastMember) affected.or(cases.VERIFIED_COMPANY_ID.eq(companyId)) else affected
        return dsl.fetchExists(
            cases,
            scope.and(
                cases.STATUS.`in`(
                    CompanyMergeCaseStatus.REVIEW_PENDING.name,
                    CompanyMergeCaseStatus.REJECTED.name,
                    CompanyMergeCaseStatus.APPEAL_SUBMITTED.name,
                    CompanyMergeCaseStatus.CLEANUP_PENDING.name,
                ),
            ),
        )
    }

    override fun deactivateCompany(
        companyId: Long,
        now: OffsetDateTime,
    ): Boolean {
        val identities = BUSINESS_IDENTITIES
        val linked = identities.VERIFIED_COMPANY_ID.eq(companyId).or(identities.UNVERIFIED_COMPANY_ID.eq(companyId))
        // 다른 활성 회사의 인증 참조를 함께 지우지 않는다.
        val shared = identities.VERIFIED_COMPANY_ID.isNotNull.and(identities.UNVERIFIED_COMPANY_ID.isNotNull)
        if (dsl.fetchExists(identities, linked.and(shared))) return false
        dsl
            .update(identities)
            .set(identities.STATUS, BusinessIdentityStatus.UNVERIFIED.name)
            .setNull(identities.VERIFIED_COMPANY_ID)
            .setNull(identities.UNVERIFIED_COMPANY_ID)
            .setNull(identities.VERIFIED_DOCUMENT_VERSION_ID)
            .setNull(identities.VERIFIED_AT)
            .setNull(identities.VERIFICATION_EVIDENCE_PURGED_AT)
            .set(identities.UPDATED_AT, now)
            .where(linked)
            .execute()
        val requests = COMPANY_MEMBERSHIP_REQUESTS
        dsl
            .update(requests)
            .set(requests.STATUS, CompanyMembershipRequestStatus.CANCELED.name)
            .set(requests.VERSION, requests.VERSION.plus(1L))
            .set(requests.COMPLETED_AT, now)
            .set(requests.UPDATED_AT, now)
            .where(requests.COMPANY_ID.eq(companyId))
            .and(requests.STATUS.eq(CompanyMembershipRequestStatus.PENDING.name))
            .execute()
        return dsl
            .update(COMPANIES)
            .set(COMPANIES.DELETED_AT, now)
            .set(COMPANIES.UPDATED_AT, now)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .execute() == 1
    }

    override fun eraseClosedCompanyRecords(
        companyId: Long,
        closedAt: OffsetDateTime,
    ): Boolean {
        if (!scheduleDocumentPurge(companyId, closedAt)) return false
        dsl
            .update(COMPANIES)
            // 미인증 회사가 아니면 대표자명이 꼭 있어야 하므로 내용만 바꾼다.
            .set(COMPANIES.REPRESENTATIVE_NAME, DSL.`when`(COMPANIES.VERIFICATION_STATUS.ne("UNVERIFIED"), ERASED_TEXT))
            .setNull(COMPANIES.PHONE)
            .setNull(COMPANIES.ZIP_CODE)
            .setNull(COMPANIES.BASE_ADDRESS)
            .setNull(COMPANIES.DETAIL_ADDRESS)
            .where(COMPANIES.ID.eq(companyId))
            .execute()
        val invitations = COMPANY_MEMBERSHIP_INVITATIONS
        dsl
            .update(invitations)
            .set(invitations.INVITED_EMAIL, ERASED_EMAIL)
            .set(invitations.INVITEE_DISPLAY_NAME, ERASED_TEXT)
            .setNull(invitations.MESSAGE)
            .set(invitations.UPDATED_AT, DSL.greatest(invitations.UPDATED_AT, DSL.value(closedAt)))
            .where(invitations.COMPANY_ID.eq(companyId))
            .execute()
        val requests = COMPANY_MEMBERSHIP_REQUESTS
        dsl
            .update(requests)
            .setNull(requests.MESSAGE)
            // 거절한 신청은 사유가 꼭 있어야 하므로 내용만 바꾼다.
            .set(requests.REJECTION_REASON, DSL.`when`(requests.REJECTION_REASON.isNotNull, ERASED_TEXT))
            .set(requests.UPDATED_AT, DSL.greatest(requests.UPDATED_AT, DSL.value(closedAt)))
            .where(requests.COMPANY_ID.eq(companyId))
            .execute()
        return true
    }

    /** 기존 서류 파기 작업이 30일 뒤 파일과 판독값, 올린 사람 이름을 지우도록 예약한다. 이미 삭제한 서류는 원래 일정을 따른다. */
    private fun scheduleDocumentPurge(
        companyId: Long,
        closedAt: OffsetDateTime,
    ): Boolean {
        val documents = COMPANY_DOCUMENTS
        val active = documents.COMPANY_ID.eq(companyId).and(documents.STATUS.eq("ACTIVE"))
        try {
            // 서류 자동 확인은 서류 다음에 회사를 잠근다. 회사를 잠근 채 서류를 기다리면 서로 멈출 수 있다.
            dsl
                .select(documents.ID)
                .from(documents)
                .where(active)
                .forUpdate()
                .noWait()
                .fetch()
        } catch (error: DataAccessException) {
            if ((error.mostSpecificCause as? SQLException)?.sqlState == "55P03") return false
            throw error
        }
        // 회사 잠금을 기다리는 동안 들어온 행은 종료 시각보다 늦을 수 있어, 행마다 더 늦은 시각을 쓴다.
        val deletedAt = DSL.greatest(documents.UPDATED_AT, DSL.value(closedAt))
        val purgeAt = DSL.field("{0} + INTERVAL '30 days'", OffsetDateTime::class.java, deletedAt)
        dsl
            .update(documents)
            .set(documents.STATUS, "DELETED")
            .set(documents.DELETED_AT, deletedAt)
            .set(documents.PURGE_AFTER, purgeAt)
            .set(documents.PURGE_STATE, "PENDING")
            .set(documents.PURGE_ATTEMPT_COUNT, 0)
            .set(documents.PURGE_NEXT_ATTEMPT_AT, purgeAt)
            .set(documents.UPDATED_AT, deletedAt)
            .where(active)
            .execute()
        return true
    }

    override fun lockPersonalDocuments(accountId: Long): List<UUID> =
        dsl
            .select(COMPANY_DOCUMENTS.ID)
            .from(COMPANY_DOCUMENTS)
            .where(COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID.eq(accountId))
            .and(COMPANY_DOCUMENTS.COMPANY_ID.isNull)
            .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
            .and(COMPANY_DOCUMENTS.STATUS.eq("ACTIVE"))
            .orderBy(COMPANY_DOCUMENTS.ID)
            .forUpdate()
            .fetch(COMPANY_DOCUMENTS.ID)
            .filterNotNull()

    override fun withdraw(
        accountId: Long,
        now: OffsetDateTime,
    ): Boolean {
        cancelInvitations(accountId, now)
        closeChangeRequests(accountId, now)
        clearNotifications(accountId, now)
        eraseCopiedProfiles(accountId)
        removeCredentials(accountId, now)
        // 회사·동의 이력의 외래 키는 유지하되 필수 이메일에는 연락 불가능한 새 값을 넣는다.
        return dsl
            .update(ACCOUNTS)
            .set(ACCOUNTS.STATUS, AccountStatus.WITHDRAWN.name)
            .set(ACCOUNTS.DELETED_AT, now)
            .set(ACCOUNTS.UPDATED_AT, now)
            .set(ACCOUNTS.EMAIL, "withdrawn-${UUID.randomUUID()}@example.invalid")
            .setNull(ACCOUNTS.NAME)
            .setNull(ACCOUNTS.BIRTH_DATE)
            .setNull(ACCOUNTS.MOBILE_PHONE)
            .setNull(ACCOUNTS.PROFILE_IMAGE_URL)
            // 현재 사진이 없어도 만료 전 업로드나 이전 사진이 있을 수 있다.
            .set(ACCOUNTS.PROFILE_PHOTO_CLEANUP_AT, now)
            .setNull(ACCOUNTS.EMAIL_VERIFIED_AT)
            .set(ACCOUNTS.TWO_FACTOR_ENABLED, false)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.STATUS.eq(AccountStatus.ACTIVE.name))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .execute() == 1
    }

    private fun cancelInvitations(
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val identities = ACCOUNT_SOCIAL_IDENTITIES
        val googleEmail =
            dsl
                .select(identities.LAST_VERIFIED_EMAIL)
                .from(identities)
                .where(identities.ACCOUNT_ID.eq(accountId))
                .and(identities.PROVIDER.eq(SocialAuthProvider.GOOGLE.name))
        val invitations = COMPANY_MEMBERSHIP_INVITATIONS
        // 연락처 이메일은 타인의 주소일 수 있다. 계정이 아직 지정되지 않은 초대만 인증 이메일로 찾는다.
        val recipient =
            invitations.INVITED_ACCOUNT_ID
                .eq(accountId)
                .or(invitations.INVITED_ACCOUNT_ID.isNull.and(invitations.INVITED_EMAIL.eq(googleEmail)))
        dsl
            .update(invitations)
            .set(invitations.STATUS, CompanyMembershipInvitationStatus.CANCELED.name)
            .setNull(invitations.TOKEN_DIGEST)
            .set(invitations.CANCELED_AT, now)
            .set(invitations.COMPLETED_AT, now)
            .set(invitations.UPDATED_AT, now)
            .set(invitations.VERSION, invitations.VERSION.plus(1L))
            .where(recipient)
            .and(invitations.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .execute()
        val deliveries = COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES
        dsl
            .update(deliveries)
            .set(deliveries.STATUS, CompanyMembershipInvitationMailStatus.SUPERSEDED.name)
            .where(deliveries.STATUS.eq(CompanyMembershipInvitationMailStatus.PENDING.name))
            .and(
                deliveries.INVITATION_ID.`in`(
                    dsl
                        .select(invitations.ID)
                        .from(invitations)
                        .where(recipient.or(invitations.CANCELED_BY_ACCOUNT_ID.eq(accountId)))
                        .and(invitations.STATUS.eq(CompanyMembershipInvitationStatus.CANCELED.name)),
                ),
            ).execute()
    }

    private fun closeChangeRequests(
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val requests = COMPANY_MEMBERSHIP_CHANGE_REQUESTS
        dsl
            .update(requests)
            .set(requests.STATUS, CompanyMembershipChangeRequestStatus.INVALIDATED.name)
            .set(requests.INVALIDATION_REASON, CompanyMembershipChangeInvalidationReason.TARGET_ENDED.name)
            .set(requests.PROCESSED_AT, now)
            .set(requests.PROCESSED_BY_ACCOUNT_ID, accountId)
            .set(requests.VERSION, requests.VERSION.plus(1L))
            .where(requests.TARGET_ACCOUNT_ID.eq(accountId))
            .and(requests.STATUS.eq(CompanyMembershipChangeRequestStatus.PENDING.name))
            .execute()
    }

    private fun clearNotifications(
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val jobs = ACCOUNT_MATCHED_BID_EMAIL_JOBS
        dsl
            .update(jobs)
            .set(jobs.STATUS, MatchedBidEmailJobStatus.INELIGIBLE.name)
            .setNull(jobs.FILTER_SNAPSHOT)
            .setNull(jobs.RECOMMENDATION_QUERIED_AT)
            .setNull(jobs.CLAIM_TOKEN)
            .setNull(jobs.CLAIM_EXPIRES_AT)
            .setNull(jobs.NEXT_ATTEMPT_AT)
            .set(jobs.UPDATED_AT, now)
            .set(jobs.COMPLETED_AT, now)
            .where(jobs.ACCOUNT_ID.eq(accountId))
            .and(
                jobs.STATUS.`in`(
                    MatchedBidEmailJobStatus.PENDING.name,
                    MatchedBidEmailJobStatus.READY.name,
                    MatchedBidEmailJobStatus.CLAIMED.name,
                    MatchedBidEmailJobStatus.RETRY_WAIT.name,
                ),
            ).execute()
        val challenges = NOTIFICATION_EMAIL_VERIFICATION_CHALLENGES
        dsl.deleteFrom(challenges).where(challenges.ACCOUNT_ID.eq(accountId)).execute()
        dsl.deleteFrom(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS).where(ACCOUNT_NOTIFICATION_EMAIL_SETTINGS.ACCOUNT_ID.eq(accountId)).execute()
        dsl.deleteFrom(ACCOUNT_NOTIFICATION_SETTINGS).where(ACCOUNT_NOTIFICATION_SETTINGS.ACCOUNT_ID.eq(accountId)).execute()
        dsl.deleteFrom(ACCOUNT_MATCHED_BID_EMAIL_SETTINGS).where(ACCOUNT_MATCHED_BID_EMAIL_SETTINGS.ACCOUNT_ID.eq(accountId)).execute()
        dsl.deleteFrom(ACCOUNT_BID_NOTICE_ALERTS).where(ACCOUNT_BID_NOTICE_ALERTS.ACCOUNT_ID.eq(accountId)).execute()
        dsl.deleteFrom(ACCOUNT_BID_NOTICE_FILTERS).where(ACCOUNT_BID_NOTICE_FILTERS.ACCOUNT_ID.eq(accountId)).execute()
        // 관리자 발송 이력과 연결된 알림은 기존 삭제 방식으로 숨기고 개인의 읽음 상태를 비운다.
        dsl
            .update(ACCOUNT_NOTIFICATIONS)
            .set(ACCOUNT_NOTIFICATIONS.DELETED_AT, DSL.coalesce(ACCOUNT_NOTIFICATIONS.DELETED_AT, now))
            .setNull(ACCOUNT_NOTIFICATIONS.READ_AT)
            .where(ACCOUNT_NOTIFICATIONS.ACCOUNT_ID.eq(accountId))
            .execute()
    }

    /** 이력에 따로 복사해 둔 이메일과 이름, 사업자번호로 조회해 둔 회사 정보를 지운다. */
    private fun eraseCopiedProfiles(accountId: Long) {
        val jobs = ACCOUNT_MATCHED_BID_EMAIL_JOBS
        val attempts = MATCHED_BID_EMAIL_ATTEMPTS
        // 발송 결과는 작업과 시도 번호, 토큰으로 찾아 저장하므로 보내는 중인 시도의 주소를 바꿔도 된다.
        dsl
            .update(attempts)
            .set(attempts.RECIPIENT_EMAIL, ERASED_EMAIL)
            .where(attempts.JOB_ID.`in`(dsl.select(jobs.ID).from(jobs).where(jobs.ACCOUNT_ID.eq(accountId))))
            .execute()
        // 계정 ID는 한 사용자에게 보낸 발송에만 있다. 발송 상태는 그대로여서 재처리 비교용 revision을 올리지 않는다.
        val dispatches = ADMIN_NOTIFICATION_DISPATCHES
        dsl
            .update(dispatches)
            .set(dispatches.TARGET_SUMMARY, WITHDRAWN_ACCOUNT)
            .where(dispatches.ACCOUNT_ID.eq(accountId))
            .execute()
        val connections = ACCOUNT_BUSINESS_CONNECTIONS
        val profiles = ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES
        dsl
            .deleteFrom(profiles)
            .where(
                profiles.CONNECTION_ID.`in`(dsl.select(connections.ID).from(connections).where(connections.ACCOUNT_ID.eq(accountId))),
            ).execute()
    }

    private fun removeCredentials(
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val sessions = ACCOUNT_LOGIN_SESSIONS
        dsl
            .update(sessions)
            .setNull(sessions.REFRESH_TOKEN_DIGEST)
            .set(sessions.REVOKED_AT, now)
            .set(sessions.REVOKE_REASON, AccountLoginSessionRevokeReason.ACCOUNT_WITHDRAWN.name)
            .set(sessions.UPDATED_AT, now)
            .where(sessions.ACCOUNT_ID.eq(accountId))
            .and(sessions.REVOKED_AT.isNull)
            .execute()
        val signups = SOCIAL_SIGNUP_TRANSACTIONS
        val identities = ACCOUNT_SOCIAL_IDENTITIES
        dsl
            .deleteFrom(signups)
            .whereExists(
                DSL
                    .selectOne()
                    .from(identities)
                    .where(identities.ACCOUNT_ID.eq(accountId))
                    .and(identities.PROVIDER.eq(signups.PROVIDER))
                    .and(identities.SUBJECT.eq(signups.SUBJECT)),
            ).execute()
        dsl.deleteFrom(identities).where(identities.ACCOUNT_ID.eq(accountId)).execute()
    }

    private companion object {
        /** 비울 수 없는 칸에 넣는 값이다. 닫힌 회사에는 대기 초대가 없어 같은 이메일을 여러 행에 써도 된다. */
        const val ERASED_EMAIL = "erased@example.invalid"
        const val ERASED_TEXT = "삭제된 정보"
        const val WITHDRAWN_ACCOUNT = "탈퇴한 사용자"
    }
}
