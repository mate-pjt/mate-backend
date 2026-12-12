package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershipchange

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.postgresql.util.PSQLException
import org.jooq.exception.DataAccessException as JooqDataAccessException
import org.springframework.dao.DataAccessException as SpringDataAccessException

/** 명명된 unique 충돌만 업무 경계 예외로 바꾸며 DB의 상세 payload를 외부 오류로 전달하지 않는다. */
internal fun <T> membershipChangeWrite(
    conflictConstraint: String? = null,
    conflict: (() -> RuntimeException)? = null,
    write: () -> T,
): T =
    try {
        write()
    } catch (exception: RuntimeException) {
        val postgres = generateSequence<Throwable>(exception) { it.cause }.filterIsInstance<PSQLException>().firstOrNull()
        if (postgres?.sqlState == "23505" && postgres.serverErrorMessage?.constraint == conflictConstraint && conflict != null) {
            throw conflict()
        }
        if (postgres != null ||
            exception is SpringDataAccessException ||
            exception is JooqDataAccessException
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "회사 구성원 변경 요청 저장에 실패했습니다.")
        }
        throw exception
    }
