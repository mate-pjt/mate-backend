package kr.co.mate.mate_api.adapter.out.persistence.auth.agreement

import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementAcceptanceInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementAcceptancePort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermPort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermRecord
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.generated.jooq.tables.records.AgreementTermsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_AGREEMENT_ACCEPTANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.AGREEMENT_TERMS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** DB current row를 현재 필수 약관 버전의 단일 원천으로 제공한다. */
@Repository
class AgreementTermPersistenceAdapter(
    private val dsl: DSLContext,
) : AgreementTermPort {
    /** 잠금 없이 가입 화면에 보여줄 current required 약관을 읽는다. */
    override fun findCurrentRequired(): List<AgreementTermRecord> = currentRequired(forShare = false)

    /** 가입 완료 transaction 동안 current required 약관을 공유 잠금으로 읽는다. */
    override fun findCurrentRequiredForShare(): List<AgreementTermRecord> = currentRequired(forShare = true)

    /** 잠금 여부 외에는 동일한 current required 조회를 사용한다. */
    private fun currentRequired(forShare: Boolean): List<AgreementTermRecord> {
        val query =
            dsl
                .selectFrom(AGREEMENT_TERMS)
                .where(AGREEMENT_TERMS.REQUIRED.isTrue)
                .and(AGREEMENT_TERMS.IS_CURRENT.isTrue)
                .orderBy(AGREEMENT_TERMS.CODE.asc())
        val records = if (forShare) query.forShare().fetch() else query.fetch()
        return records.map { it.toRecord() }
    }

    /** 약관 DB 행을 code enum과 필수 값이 검증된 record로 변환한다. */
    private fun AgreementTermsRecord.toRecord(): AgreementTermRecord =
        AgreementTermRecord(
            code = required(code, "약관 코드가 없습니다.").toAgreementCode(),
            version = required(version, "약관 버전이 없습니다."),
            title = required(title, "약관 제목이 없습니다."),
            publishedAt = required(publishedAt, "약관 게시 시각이 없습니다."),
            content = content,
        )

    /** 지원하지 않는 약관 코드를 내부 저장 오류로 구분한다. */
    private fun String.toAgreementCode(): AgreementCode =
        runCatching { AgreementCode.valueOf(this) }
            .getOrElse { persistenceError("저장된 약관 코드가 올바르지 않습니다. code=$this") }

    /** nullable jOOQ 값을 필수 저장값으로 변환한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 약관 catalog 저장 불변식 오류를 공통 내부 오류로 바꾼다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

/** Account별 약관 code·version 수락 증거를 immutable row로 추가한다. */
@Repository
class AgreementAcceptancePersistenceAdapter(
    private val dsl: DSLContext,
) : AgreementAcceptancePort {
    /** transaction이 검증한 약관 수락 목록을 같은 Account에 일괄 저장한다. */
    override fun insertAll(commands: List<AgreementAcceptanceInsertCommand>) {
        commands.forEach { command ->
            dsl
                .insertInto(ACCOUNT_AGREEMENT_ACCEPTANCES)
                .set(ACCOUNT_AGREEMENT_ACCEPTANCES.ACCOUNT_ID, command.accountId)
                .set(ACCOUNT_AGREEMENT_ACCEPTANCES.AGREEMENT_CODE, command.code.name)
                .set(ACCOUNT_AGREEMENT_ACCEPTANCES.AGREEMENT_VERSION, command.version)
                .set(ACCOUNT_AGREEMENT_ACCEPTANCES.ACCEPTED_AT, command.acceptedAt)
                .execute()
        }
    }
}
