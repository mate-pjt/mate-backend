package kr.co.mate.mate_api.domain.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

/** 수기 capability 입력 검증과 stable aggregate의 create·update·remove 전이를 결정한다. */
object CompanyCapabilityManualPolicy {
    /** 표시명·정규화 identity와 전체 수기값을 검증한다. */
    fun validateCreate(
        rawSubject: String,
        amountKrw: BigDecimal,
        assessmentYear: Int?,
        representativeLicense: Boolean?,
        currentYear: Int,
    ): CompanyCapabilityManualInput {
        val subject = rawSubject.trim()
        require(subject.isNotEmpty() && subject.length <= CompanyProfileManualLimits.MAX_SUBJECT_LENGTH)
        require(subject.none(Char::isISOControl))
        val normalized = IndustryNameNormalizer.normalize(subject)
        require(normalized.isNotBlank())
        return CompanyCapabilityManualInput(
            subject,
            normalized,
            validateValues(amountKrw, assessmentYear, representativeLicense, currentYear),
        )
    }

    /** 수정 가능한 원 단위 금액과 nullable 평가연도를 검증하고 대표면허 상태를 보존한다. */
    fun validateValues(
        amountKrw: BigDecimal,
        assessmentYear: Int?,
        representativeLicense: Boolean?,
        currentYear: Int,
    ): CompanyCapabilityManualValues {
        require(amountKrw.scale() <= 0)
        require(amountKrw.signum() >= 0 && amountKrw <= CompanyProfileManualLimits.MAX_CAPABILITY_AMOUNT)
        require(assessmentYear == null || assessmentYear in CompanyProfileManualLimits.MIN_ASSESSMENT_YEAR..currentYear)
        return CompanyCapabilityManualValues(amountKrw, assessmentYear, representativeLicense)
    }

    /** 동일 identity의 active row는 충돌시키고 inactive row는 stable ID로 재활성화한다. */
    fun planCreate(
        current: CompanyCapabilityManualCurrent?,
        input: CompanyCapabilityManualInput,
    ): CompanyCapabilityCreatePlan =
        when {
            current == null -> CompanyCapabilityCreatePlan.Insert(input)
            current.isActive -> CompanyCapabilityCreatePlan.Duplicate
            else -> CompanyCapabilityCreatePlan.Reactivate(input, current.version + 1)
        }

    /** exact version을 확인하고 같은 ADMIN_MANUAL 값만 저장 변경 없는 replay로 처리한다. */
    fun planUpdate(
        current: CompanyCapabilityManualCurrent,
        expectedVersion: Long,
        values: CompanyCapabilityManualValues,
    ): CompanyCapabilityUpdatePlan =
        when {
            !current.isActive -> CompanyCapabilityUpdatePlan.NotFound
            expectedVersion <= 0L || current.version != expectedVersion -> CompanyCapabilityUpdatePlan.VersionConflict
            current.amountKrw.compareTo(values.amountKrw) == 0 &&
                current.assessmentYear == values.assessmentYear &&
                current.representativeLicense == values.representativeLicense &&
                current.valueSource == CompanyProfileValueSource.ADMIN_MANUAL -> CompanyCapabilityUpdatePlan.NoOp
            else -> CompanyCapabilityUpdatePlan.Update(values, current.version + 1)
        }

    /** active row만 manual REMOVE history를 남기고 비활성화한다. */
    fun planDelete(current: CompanyCapabilityManualCurrent?): CompanyCapabilityDeletePlan =
        if (current?.isActive == true) {
            CompanyCapabilityDeletePlan.Remove(current.version + 1)
        } else {
            CompanyCapabilityDeletePlan.NotFound
        }
}

/** 검증된 수기 capability 값이다. 문자열 표현에서 금액과 표시명을 숨긴다. */
data class CompanyCapabilityManualInput(
    val subjectName: String,
    val normalizedSubjectName: String,
    val values: CompanyCapabilityManualValues,
) {
    override fun toString(): String = "CompanyCapabilityManualInput(values=[REDACTED])"
}

/** 검증된 capability 금액·연도·대표면허 전체 값이다. */
data class CompanyCapabilityManualValues(
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
) {
    override fun toString(): String = "CompanyCapabilityManualValues(values=[REDACTED])"
}

/** 잠근 capability stable row에서 transition에 필요한 값만 보유한다. */
data class CompanyCapabilityManualCurrent(
    val id: UUID,
    val displayIndustryId: Long,
    val normalizedSubjectName: String,
    val subjectName: String,
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
    val valueSource: CompanyProfileValueSource,
    val version: Long,
    val isActive: Boolean,
    val confirmedAt: OffsetDateTime,
) {
    override fun toString(): String = "CompanyCapabilityManualCurrent(id=$id, version=$version, isActive=$isActive, values=[REDACTED])"
}

/** 동일 capability identity의 신규·재활성화·중복 판단이다. */
sealed interface CompanyCapabilityCreatePlan {
    data class Insert(
        val input: CompanyCapabilityManualInput,
    ) : CompanyCapabilityCreatePlan

    data class Reactivate(
        val input: CompanyCapabilityManualInput,
        val version: Long,
    ) : CompanyCapabilityCreatePlan

    data object Duplicate : CompanyCapabilityCreatePlan
}

/** capability exact version 수정의 저장·replay·오류 판단이다. */
sealed interface CompanyCapabilityUpdatePlan {
    data class Update(
        val values: CompanyCapabilityManualValues,
        val version: Long,
    ) : CompanyCapabilityUpdatePlan

    data object NoOp : CompanyCapabilityUpdatePlan

    data object NotFound : CompanyCapabilityUpdatePlan

    data object VersionConflict : CompanyCapabilityUpdatePlan
}

/** capability 비활성화 가능 여부와 다음 version이다. */
sealed interface CompanyCapabilityDeletePlan {
    data class Remove(
        val version: Long,
    ) : CompanyCapabilityDeletePlan

    data object NotFound : CompanyCapabilityDeletePlan
}
