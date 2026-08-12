package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.SignupGrantRecord
import kr.co.mate.mate_api.domain.common.vo.Email
import java.util.UUID

/** 가입 권한을 저장하고 소비·무효화 transaction을 위해 잠근다. */
interface SignupGrantPort {
    /** 신규 가입 권한을 저장한다. */
    fun insert(command: SignupGrantInsertCommand): SignupGrantRecord

    /** 가입 권한을 ID로 조회한다. */
    fun findById(grantId: UUID): SignupGrantRecord?

    /** BCrypt 전에 DB 잠금 없이 제출 토큰에 해당하는 활성 가입 권한을 예비 조회한다. */
    fun findByTokenDigest(tokenDigest: String): SignupGrantRecord?

    /** 가입 권한 상태 전이 transaction을 위해 ID로 잠금 조회한다. */
    fun findByIdForUpdate(grantId: UUID): SignupGrantRecord?

    /** 가입 처리 중 같은 토큰이 두 번 사용되지 않도록 토큰 검증값에 해당하는 활성 권한을 잠가 조회한다. */
    fun findByTokenDigestForUpdate(tokenDigest: String): SignupGrantRecord?

    /** 인증번호 확인 transaction에서 같은 이메일의 기존 활성 권한을 잠금 조회한다. */
    fun findActiveByEmailForUpdate(email: Email): SignupGrantRecord?

    /** 잠근 가입 권한의 소비 또는 무효화 값을 갱신한다. */
    fun update(command: SignupGrantUpdateCommand): Boolean
}
