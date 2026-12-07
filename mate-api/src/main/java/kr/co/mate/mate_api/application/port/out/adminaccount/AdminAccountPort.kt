package kr.co.mate.mate_api.application.port.out.adminaccount

import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import java.time.OffsetDateTime

/** 관리자 계정 허용 목록과 그 변경 이력을 저장하고 읽는다. */
interface AdminAccountPort {
    /**
     * 모든 관리자 계정을 읽는다.
     * @return id 오름차순 목록. 계정이 없으면 빈 목록
     */
    fun findAll(): List<AdminAccount>

    /**
     * 관리자 계정 하나를 공유 잠금으로 읽는다. 같은 계정을 바꾸는 거래가 진행 중이면 끝나기를 기다린 뒤 바뀐 값을 읽는다.
     * 공유 잠금끼리는 서로 막지 않으므로 세션 발급처럼 같은 계정을 공유 잠금으로 읽는 거래와는 함께 진행된다.
     * @param adminAccountId 계정 ID
     * @return 계정. 없으면 null
     */
    fun findByIdForShare(adminAccountId: Long): AdminAccount?

    /**
     * 같은 이메일이 없을 때만 ACTIVE 계정을 추가한다. 동시에 같은 이메일을 추가해도 한 건만 저장된다.
     * @param email 이미 정규화한 이메일
     * @param role 새 계정의 역할
     * @param createdBy 추가를 요청한 인증 주체
     * @param now 서버가 정한 처리 시각
     * @return 저장된 계정. 같은 이메일이 이미 있으면 null
     */
    fun insertIfAbsent(
        email: String,
        role: AdminRole,
        createdBy: String,
        now: OffsetDateTime,
    ): AdminAccount?

    /**
     * 대상 계정과 현재 사용 중인 최고 관리자 계정을 거래가 끝날 때까지 함께 잠그고 읽는다.
     * 다른 요청이 이 계정들을 바꾸려면 이 거래가 끝나기를 기다려야 하므로, 읽은 최고 관리자 수가 변경 시점까지 유지된다.
     * @param adminAccountId 바꾸려는 계정 ID
     * @return 잠근 계정들. 대상 계정이 없으면 목록에 포함되지 않는다
     */
    fun lockWithActiveSuperAdmins(adminAccountId: Long): List<AdminAccount>

    /**
     * 같은 거래에서 잠근 계정의 역할과 사용 상태를 바꾼다.
     * @param adminAccountId 잠근 계정 ID
     * @param role 변경 뒤 역할
     * @param status 변경 뒤 사용 상태
     * @param now 서버가 정한 처리 시각
     * @return 변경 뒤 계정
     */
    fun update(
        adminAccountId: Long,
        role: AdminRole,
        status: AdminAccountStatus,
        now: OffsetDateTime,
    ): AdminAccount

    /**
     * 계정 변경 이력 한 건을 추가한다. 이력은 고치거나 지우지 않는다.
     * @param account 변경이 끝난 뒤의 계정. 이 계정의 역할과 상태를 이력에 남긴다
     * @param action 무엇이 바뀌었는지
     * @param actor 변경을 요청한 인증 주체
     * @param now 계정 변경과 같은 처리 시각
     */
    fun appendEvent(
        account: AdminAccount,
        action: AdminAccountAction,
        actor: String,
        now: OffsetDateTime,
    )
}
