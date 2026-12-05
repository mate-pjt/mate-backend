package kr.co.mate.mate_api.application.port.input.adminaccount

import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminRole

/**
 * 관리자 계정을 추가할 때 입력 adapter가 넘기는 값이다.
 *
 * @property email 사용자가 입력한 그대로의 이메일. 정규화와 형식 검사는 use case가 한다.
 * @property actor 인증으로 확인한 요청 주체의 이름. 요청 본문에서 받지 않는다.
 */
data class CreateAdminAccountCommand(
    val email: String,
    val role: AdminRole,
    val actor: String,
)

/** 관리자 화면 로그인 허용 목록을 조회하고 계정을 추가한다. 추가는 이력을 남긴다. */
interface AdminAccountUseCase {
    /**
     * 사용 중지된 계정을 포함한 모든 관리자 계정을 읽는다. 관리자 수가 적어 페이지를 나누지 않는다.
     * @return 추가된 순서(id 오름차순)의 전체 목록. 아직 계정이 없으면 빈 목록
     */
    fun list(): List<AdminAccount>

    /**
     * 새 관리자 계정을 ACTIVE 상태로 추가하고 CREATED 이력을 남긴다.
     * 실패: 이메일 형식이 틀리면 INVALID_INPUT_VALUE, 이미 같은 이메일(대소문자·앞뒤 공백 무시)이 있으면
     * ADMIN_ACCOUNT_EMAIL_DUPLICATED 업무 오류다.
     * @param command 이메일, 역할, 요청 주체
     * @return 저장된 계정
     */
    fun create(command: CreateAdminAccountCommand): AdminAccount
}
