package kr.co.mate.mate_api.application.port.out.account

import java.time.OffsetDateTime
import java.util.UUID

/** 탈퇴 트랜잭션에서 회사 자료와 개인 자료의 경계를 지키는 저장 작업이다. */
interface AccountWithdrawalPort {
    /**
     * 로그인 완료와 같은 잠금 순서가 되도록 계정보다 먼저 본인 인증 시도를 정리한다.
     *
     * @param accountId 탈퇴를 요청한 본인 계정
     */
    fun deleteLoginAttempts(accountId: Long)

    /**
     * 계정을 기다리는 동안 새로 완료된 소셜 로그인 시도가 있는지 잠금 없이 확인한다.
     *
     * @param accountId 잠근 계정
     * @return 인증 시도부터 다시 잠가야 하면 참
     */
    fun hasLoginAttempts(accountId: Long): Boolean

    /**
     * 계정과 회사 잠금을 얻은 뒤 DB가 기록한 시각을 기준으로 종료 시각을 정한다.
     *
     * @return 트랜잭션 시작 시각이 아닌 조회 시점의 DB 시각
     */
    fun databaseNow(): OffsetDateTime

    /**
     * 회사 인증과 같은 순서로 사업자번호 연결을 회사보다 먼저 잠근다.
     *
     * @param companyId 현재 소속 회사. 번호 연결이 없다면 잠글 행이 없다.
     */
    fun lockBusinessIdentity(companyId: Long)

    /**
     * 회사 잠금 안에서 다른 활성 소속이 남아 있는지 확인한다.
     *
     * @param companyId 탈퇴자의 현재 회사
     * @param accountId 본인 소속을 제외하기 위한 탈퇴 계정
     * @return 다른 활성 팀원이 있으면 참, 본인뿐이면 거짓
     */
    fun hasOtherMembers(
        companyId: Long,
        accountId: Long,
    ): Boolean

    /**
     * 통합 검토에 필요한 소속인지 확인한다.
     *
     * @param companyId 잠근 회사
     * @param membershipId 탈퇴자의 활성 소속
     * @param lastMember 본인뿐이면 대상 회사 자체의 비활성화가 검토에 영향을 주는지도 확인한다.
     * @return 진행 중인 검토의 소속이나 회사를 보존해야 하면 참
     */
    fun isMembershipLocked(
        companyId: Long,
        membershipId: Long,
        lastMember: Boolean,
    ): Boolean

    /**
     * 기존 회사 자료를 남기고 사업자번호에 연결된 현재 회사 참조만 해제한다.
     *
     * @param companyId 마지막 소속을 종료한 회사
     * @param now 회사 비활성화와 대기 신청 종료에 쓸 시각
     * @return 비활성화했으면 참, 다른 회사가 함께 연결됐거나 상태가 달라졌으면 거짓이며 탈퇴를 되돌려야 한다.
     */
    fun deactivateCompany(
        companyId: Long,
        now: OffsetDateTime,
    ): Boolean

    /**
     * 닫힌 회사의 서류를 30일 뒤 파기하도록 예약하고, 회사의 대표자명·주소·전화번호와
     * 초대·소속 신청에 남은 이름·이메일, 직접 쓴 글을 바로 지운다.
     * 초대한 사람이 탈퇴해도 받은 사람의 이메일은 초대에 남기 때문에 회사가 닫힐 때 따로 지워야 한다.
     * 대기 중이던 초대를 모두 끝낸 뒤 회사 종료와 같은 트랜잭션에서 부른다.
     *
     * @param companyId 마지막 구성원이 떠났거나 운영자가 인증을 취소해 비활성화한 회사
     * @param closedAt 회사 종료 시각이며 서류 보관 30일의 시작
     * @return 정리했으면 참. 서류를 다른 작업이 쓰는 중이면 거짓이며 회사 종료까지 되돌려야 한다.
     */
    fun eraseClosedCompanyRecords(
        companyId: Long,
        closedAt: OffsetDateTime,
    ): Boolean

    /**
     * 회사 귀속 전인 본인 임시 서류만 잠가 반환한다.
     *
     * @param accountId 서류를 업로드한 탈퇴 계정
     * @return 삭제할 서류 ID 목록. 이미 귀속됐거나 삭제한 서류는 제외한다.
     */
    fun lockPersonalDocuments(accountId: Long): List<UUID>

    /**
     * 계정에 속한 대기 요청과 개인 정보를 정리하고 모든 세션을 폐기한다. 직접 올린 개인 사진의 파일 삭제를 함께 예약한다.
     *
     * @param accountId 인증과 인계 검증을 마치고 잠근 본인 계정
     * @param now 계정과 세션의 종료 시각
     * @return 활성 계정을 탈퇴 처리했으면 참, 거짓이면 탈퇴 트랜잭션 전체를 되돌려야 한다.
     */
    fun withdraw(
        accountId: Long,
        now: OffsetDateTime,
    ): Boolean
}
