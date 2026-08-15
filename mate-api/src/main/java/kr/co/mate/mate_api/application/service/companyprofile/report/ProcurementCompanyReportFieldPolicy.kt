package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFailureWriteModel
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.IndustryNameNormalizer
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportObservationMergePolicy
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Locale

/** report row의 식별자·금액·Y/N 값을 안전한 field 결과로 변환한다. */
@Component
class ProcurementCompanyReportFieldPolicy {
    /** field 오류를 원문 없는 고정 failure로 변환하고 유효 row만 반환한다. */
    fun parse(row: ProcurementCompanyReportRawRow): ProcurementCompanyReportFieldResult {
        val businessNumber =
            try {
                BusinessNumber.of(row.rawBusinessNumber).value
            } catch (exception: MateException) {
                return failure(
                    row,
                    "INVALID_BUSINESS_NUMBER",
                    BUSINESS_NUMBER,
                    "사업자등록번호 형식이 올바르지 않습니다.",
                    digestPrefix(row.rawBusinessNumber),
                )
            }
        val rawCompanyName = row.rawCompanyName.trim().takeIf(String::isNotEmpty)
        if (rawCompanyName != null && rawCompanyName.length > MAX_COMPANY_NAME_LENGTH) {
            return failure(row, "COMPANY_NAME_TOO_LONG", COMPANY_NAME, "업체명 길이 제한을 초과했습니다.")
        }
        val rawCompanyType = row.rawCompanyType.trim().takeIf(String::isNotEmpty)
        if (rawCompanyType != null && rawCompanyType.length > MAX_COMPANY_TYPE_LENGTH) {
            return failure(row, "COMPANY_TYPE_TOO_LONG", COMPANY_TYPE, "기업구분 길이 제한을 초과했습니다.")
        }
        val rawIndustryName = row.rawIndustryName.trim()
        val normalizedIndustryName = IndustryNameNormalizer.normalize(rawIndustryName)
        if (rawIndustryName.isEmpty() || rawIndustryName.length > MAX_INDUSTRY_NAME_LENGTH || normalizedIndustryName.isEmpty()) {
            return failure(row, "INVALID_INDUSTRY_NAME", INDUSTRY_NAME, "면허업종 값이 올바르지 않습니다.")
        }
        val amount = parseAmount(row.rawCapabilityAmount) ?: return invalidAmount(row)
        val representative = parseBoolean(row.rawRepresentativeLicense) ?: return invalidFlag(row, REPRESENTATIVE_LICENSE)
        val women = parseCertification(row.rawWomenCertification) ?: return invalidFlag(row, WOMEN_CERTIFICATION)
        val disabled = parseCertification(row.rawDisabledCertification) ?: return invalidFlag(row, DISABLED_CERTIFICATION)
        val social = parseCertification(row.rawSocialCertification) ?: return invalidFlag(row, SOCIAL_CERTIFICATION)

        return ProcurementCompanyReportFieldResult.Success(
            ProcurementCompanyReportValidatedRow(
                sourceRowNumber = row.sourceRowNumber,
                businessNumber = businessNumber,
                rawCompanyName = rawCompanyName,
                rawCompanyType = rawCompanyType,
                rawIndustryName = rawIndustryName,
                normalizedSourceName = normalizedIndustryName,
                rawAmountText = amount.rawValue,
                amountKrw = amount.value,
                rawRepresentativeLicense = representative.rawValue,
                representativeLicense = representative.value,
                rawWomenCertification = women.rawValue,
                womenCertification = women.status,
                rawDisabledCertification = disabled.rawValue,
                disabledCertification = disabled.status,
                rawSocialCertification = social.rawValue,
                socialCertification = social.status,
                capabilityFingerprint =
                    ProcurementCompanyReportObservationMergePolicy.capabilityFingerprint(
                        normalizedSourceName = normalizedIndustryName,
                        amountKrw = amount.value,
                        representativeLicense = representative.value,
                    ),
            ),
        )
    }

    private fun parseAmount(rawValue: String): ParsedAmount? {
        val value = rawValue.trim()
        if (value.length > MAX_AMOUNT_TEXT_LENGTH) return null
        if (value.isEmpty()) return ParsedAmount("", null)
        if (!PLAIN_AMOUNT.matches(value) && !COMMA_AMOUNT.matches(value)) return null
        val digits = value.replace(",", "")
        if (digits.length > MAX_AMOUNT_DIGITS) return null
        return ParsedAmount(value, BigInteger(digits))
    }

    private fun parseBoolean(rawValue: String): ParsedBoolean? =
        when (val value = rawValue.trim()) {
            "Y" -> ParsedBoolean(value, true)
            "N" -> ParsedBoolean(value, false)
            "" -> ParsedBoolean(value, null)
            else -> null
        }

    private fun parseCertification(rawValue: String): ParsedCertification? =
        when (val value = rawValue.trim()) {
            "Y" -> ParsedCertification(value, ProcurementCompanyCertificationStatus.YES)
            "N" -> ParsedCertification(value, ProcurementCompanyCertificationStatus.NO)
            "" -> ParsedCertification(value, ProcurementCompanyCertificationStatus.UNKNOWN)
            else -> null
        }

    private fun invalidAmount(row: ProcurementCompanyReportRawRow) =
        failure(row, "INVALID_CAPABILITY_AMOUNT", CAPABILITY_AMOUNT, "시공능력평가금액 형식이 올바르지 않습니다.")

    private fun invalidFlag(
        row: ProcurementCompanyReportRawRow,
        fieldName: String,
    ) = failure(row, "INVALID_YN_VALUE", fieldName, "Y/N 값이 올바르지 않습니다.")

    private fun failure(
        row: ProcurementCompanyReportRawRow,
        errorCode: String,
        fieldName: String,
        message: String,
        evidenceDigestPrefix: String? = null,
    ) = ProcurementCompanyReportFieldResult.Failure(
        ProcurementCompanyReportFailureWriteModel(
            sourceRowNumber = row.sourceRowNumber,
            errorCode = errorCode,
            fieldName = fieldName,
            failureMessage = message,
            evidenceDigestPrefix = evidenceDigestPrefix,
        ),
    )

    private fun digestPrefix(value: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
            .take(DIGEST_PREFIX_LENGTH)

    private data class ParsedAmount(
        val rawValue: String,
        val value: BigInteger?,
    )

    private data class ParsedBoolean(
        val rawValue: String,
        val value: Boolean?,
    )

    private data class ParsedCertification(
        val rawValue: String,
        val status: ProcurementCompanyCertificationStatus,
    )

    private companion object {
        const val COMPANY_NAME = "업체명"
        const val BUSINESS_NUMBER = "사업자등록번호"
        const val COMPANY_TYPE = "기업구분"
        const val INDUSTRY_NAME = "면허업종"
        const val REPRESENTATIVE_LICENSE = "대표면허여부"
        const val WOMEN_CERTIFICATION = "여성기업인증여부"
        const val DISABLED_CERTIFICATION = "장애인기업인증여부"
        const val SOCIAL_CERTIFICATION = "사회적기업인증여부"
        const val CAPABILITY_AMOUNT = "시공능력평가금액"
        const val MAX_COMPANY_NAME_LENGTH = 300
        const val MAX_COMPANY_TYPE_LENGTH = 100
        const val MAX_INDUSTRY_NAME_LENGTH = 300
        const val MAX_AMOUNT_TEXT_LENGTH = 100
        const val MAX_AMOUNT_DIGITS = 20
        const val DIGEST_PREFIX_LENGTH = 12
        val PLAIN_AMOUNT = Regex("0|[1-9][0-9]*")
        val COMMA_AMOUNT = Regex("[1-9][0-9]{0,2}(,[0-9]{3})+")
    }
}

/** report field 검증의 성공 row 또는 안전한 failure다. */
sealed interface ProcurementCompanyReportFieldResult {
    data class Success(
        val row: ProcurementCompanyReportValidatedRow,
    ) : ProcurementCompanyReportFieldResult

    data class Failure(
        val failure: ProcurementCompanyReportFailureWriteModel,
    ) : ProcurementCompanyReportFieldResult
}

/** 원문을 보존하면서 DB 제약을 통과하도록 검증된 report row다. */
data class ProcurementCompanyReportValidatedRow(
    val sourceRowNumber: Int,
    val businessNumber: String,
    val rawCompanyName: String?,
    val rawCompanyType: String?,
    val rawIndustryName: String,
    val normalizedSourceName: String,
    val rawAmountText: String?,
    val amountKrw: BigInteger?,
    val rawRepresentativeLicense: String?,
    val representativeLicense: Boolean?,
    val rawWomenCertification: String,
    val womenCertification: ProcurementCompanyCertificationStatus,
    val rawDisabledCertification: String,
    val disabledCertification: ProcurementCompanyCertificationStatus,
    val rawSocialCertification: String,
    val socialCertification: ProcurementCompanyCertificationStatus,
    val capabilityFingerprint: String,
) {
    override fun toString(): String = "ProcurementCompanyReportValidatedRow(sourceRowNumber=$sourceRowNumber, fields=[REDACTED])"
}
