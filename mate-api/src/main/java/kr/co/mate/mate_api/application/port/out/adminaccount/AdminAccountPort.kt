package kr.co.mate.mate_api.application.port.out.adminaccount

import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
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
