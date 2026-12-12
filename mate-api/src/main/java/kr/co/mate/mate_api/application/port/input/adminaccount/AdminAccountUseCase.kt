package kr.co.mate.mate_api.application.port.input.adminaccount

import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import java.time.OffsetDateTime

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

/**
 * 관리자 계정의 역할이나 사용 상태를 바꿀 때 입력 adapter가 넘기는 값이다.
 *
 * @property role null이면 역할을 그대로 둔다
 * @property status null이면 사용 상태를 그대로 둔다
 * @property actor 인증으로 확인한 요청 주체의 이름
 */
data class UpdateAdminAccountCommand(
    val adminAccountId: Long,
    val role: AdminRole?,
    val status: AdminAccountStatus?,
    val actor: String,
)

/**
 * 임시 비밀번호를 발급할 때 입력 adapter가 넘기는 값이다.
 *
 * @property actor 인증으로 확인한 요청 주체의 이름
 */
data class IssueTemporaryPasswordCommand(
    val adminAccountId: Long,
    val actor: String,
)

/** 새로 발급한 임시 비밀번호 원문과 만료 시각이다. 원문은 이 응답에서 한 번만 보여 주고 어디에도 남기지 않는다. */
class IssuedTemporaryPassword(
    val temporaryPassword: String,
    val expiresAt: OffsetDateTime,
) {
    /** 원문이 로그에 남지 않게 한다. */
    override fun toString(): String = "IssuedTemporaryPassword(temporaryPassword=[REDACTED], expiresAt=$expiresAt)"
}

/** 관리자 화면 로그인 허용 목록을 조회하고, 계정을 추가하거나 역할·사용 상태를 바꾼다. 실제 변경은 모두 이력을 남긴다. */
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

    /**
     * 관리자 계정의 역할이나 사용 상태를 바꾼다. 바뀐 항목마다 이력을 한 건씩 남기고,
     * 요청 값이 현재 값과 같으면 아무것도 바꾸지 않고 이력 없이 현재 계정을 돌려준다.
     * 사용 중인 최고 관리자가 한 명도 남지 않게 되는 변경은 거절한다. 그래야 누군가는 계속 관리자를 관리할 수 있다.
     * 실패: role과 status가 모두 없으면 INVALID_INPUT_VALUE, 계정이 없으면 ADMIN_ACCOUNT_NOT_FOUND,
     * 마지막 사용 중 최고 관리자를 내리거나 막으면 ADMIN_ACCOUNT_LAST_SUPER_ADMIN 업무 오류다.
     * @param command 대상 계정 ID, 바꿀 역할·상태(둘 중 하나 이상), 요청 주체
     * @return 변경 뒤의 계정
     */
    fun update(command: UpdateAdminAccountCommand): AdminAccount

    /**
     * 계정에 새 임시 비밀번호를 발급한다. 한 거래에서 비밀번호를 임시 비밀번호로 바꾸고(24시간 유효),
     * 실패 횟수·잠금을 지우고, 그 계정의 열린 세션을 모두 끝내고, TEMPORARY_PASSWORD_ISSUED 이력을 남긴다.
     * 다시 발급하면 앞의 임시 비밀번호는 더 이상 맞지 않는다.
     * 실패: 계정이 없으면 ADMIN_ACCOUNT_NOT_FOUND 업무 오류다.
     * @param command 대상 계정 ID와 요청 주체
     * @return 임시 비밀번호 원문과 만료 시각
     */
    fun issueTemporaryPassword(command: IssueTemporaryPasswordCommand): IssuedTemporaryPassword
}
