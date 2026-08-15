package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFailureWriteModel
import kr.co.mate.mate_api.global.config.properties.ProcurementCompanyReportProperties
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.springframework.stereotype.Component

/** exact 9개 header를 찾아 report row를 raw application model로 변환한다. */
@Component
class ProcurementCompanyReportParser(
    private val reader: BoundedUtf16TsvReader,
    private val properties: ProcurementCompanyReportProperties,
) {
    /** 실제 export에서 확인되지 않은 alias나 preamble date를 추정하지 않고 row event를 순차 전달한다. */
    fun parse(
        source: ReopenableProcurementCompanyReportUploadSource,
        consumer: (ProcurementCompanyReportParseEvent) -> Unit,
    ) {
        var header: Map<String, Int>? = null
        var dataRowCount = 0

        source.openStream().use { input ->
            reader.read(input) { record ->
                val currentHeader = header
                if (currentHeader == null) {
                    header = findHeader(record, header)
                    return@read
                }
                if (record.fields.all(String::isBlank)) return@read
                dataRowCount += 1
                if (dataRowCount > properties.maxRows) {
                    throw ProcurementCompanyReportParsingException(
                        ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED,
                        "ROW_LIMIT_EXCEEDED",
                        "보고서 row 수 제한을 초과했습니다.",
                    )
                }
                if (currentHeader.values.any { it >= record.fields.size }) {
                    consumer(
                        ProcurementCompanyReportParseEvent.RowFailure(
                            ProcurementCompanyReportFailureWriteModel(
                                sourceRowNumber = record.logicalRecordNumber,
                                errorCode = "COLUMN_COUNT_MISMATCH",
                                fieldName = null,
                                failureMessage = "필수 column을 읽을 수 없는 row입니다.",
                                evidenceDigestPrefix = null,
                            ),
                        ),
                    )
                    return@read
                }
                consumer(ProcurementCompanyReportParseEvent.DataRow(record.toRawRow(currentHeader)))
            }
        }
        if (header == null) {
            throw ProcurementCompanyReportParsingException(
                ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT,
                "REQUIRED_HEADER_NOT_FOUND",
                "확인된 필수 header를 찾을 수 없습니다.",
            )
        }
    }

    private fun findHeader(
        record: BoundedTsvRecord,
        currentHeader: Map<String, Int>?,
    ): Map<String, Int>? {
        if (currentHeader != null) return currentHeader
        if (record.logicalRecordNumber > properties.maxPreambleRecords) {
            throw ProcurementCompanyReportParsingException(
                ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT,
                "REQUIRED_HEADER_NOT_FOUND",
                "허용된 머리말 범위에서 필수 header를 찾을 수 없습니다.",
            )
        }
        val indexes =
            REQUIRED_HEADERS.associateWith { header ->
                record.fields
                    .withIndex()
                    .filter { it.value == header }
                    .map { it.index }
            }
        if (indexes.values.any { it.size > 1 }) {
            throw ProcurementCompanyReportParsingException(
                ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT,
                "DUPLICATE_REQUIRED_HEADER",
                "중복된 필수 header가 있습니다.",
            )
        }
        if (indexes.values.any(List<Int>::isEmpty)) return null
        return indexes.mapValues { it.value.single() }
    }

    private fun BoundedTsvRecord.toRawRow(header: Map<String, Int>) =
        ProcurementCompanyReportRawRow(
            sourceRowNumber = logicalRecordNumber,
            rawCompanyName = fields.getValue(header, COMPANY_NAME),
            rawBusinessNumber = fields.getValue(header, BUSINESS_NUMBER),
            rawCompanyType = fields.getValue(header, COMPANY_TYPE),
            rawIndustryName = fields.getValue(header, INDUSTRY_NAME),
            rawRepresentativeLicense = fields.getValue(header, REPRESENTATIVE_LICENSE),
            rawWomenCertification = fields.getValue(header, WOMEN_CERTIFICATION),
            rawDisabledCertification = fields.getValue(header, DISABLED_CERTIFICATION),
            rawSocialCertification = fields.getValue(header, SOCIAL_CERTIFICATION),
            rawCapabilityAmount = fields.getValue(header, CAPABILITY_AMOUNT),
        )

    private fun List<String>.getValue(
        header: Map<String, Int>,
        name: String,
    ): String = get(header.getValue(name))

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
        val REQUIRED_HEADERS =
            setOf(
                COMPANY_NAME,
                BUSINESS_NUMBER,
                COMPANY_TYPE,
                INDUSTRY_NAME,
                REPRESENTATIVE_LICENSE,
                WOMEN_CERTIFICATION,
                DISABLED_CERTIFICATION,
                SOCIAL_CERTIFICATION,
                CAPABILITY_AMOUNT,
            )
    }
}

/** parser가 순차 전달하는 raw data row 또는 구조적으로 복구 가능한 row failure다. */
sealed interface ProcurementCompanyReportParseEvent {
    val sourceRowNumber: Int

    /** 필수 header에서 읽은 원문을 application validation으로 전달한다. */
    data class DataRow(
        val row: ProcurementCompanyReportRawRow,
    ) : ProcurementCompanyReportParseEvent {
        override val sourceRowNumber: Int = row.sourceRowNumber

        override fun toString(): String = "DataRow(sourceRowNumber=$sourceRowNumber, raw=[REDACTED])"
    }

    /** 구조를 신뢰할 수 있지만 필수 column이 부족한 row failure다. */
    data class RowFailure(
        val failure: ProcurementCompanyReportFailureWriteModel,
    ) : ProcurementCompanyReportParseEvent {
        override val sourceRowNumber: Int = failure.sourceRowNumber
    }
}

/** 확인된 9개 header에서 읽은 한 row이며 모든 원문을 문자열 출력에서 숨긴다. */
data class ProcurementCompanyReportRawRow(
    val sourceRowNumber: Int,
    val rawCompanyName: String,
    val rawBusinessNumber: String,
    val rawCompanyType: String,
    val rawIndustryName: String,
    val rawRepresentativeLicense: String,
    val rawWomenCertification: String,
    val rawDisabledCertification: String,
    val rawSocialCertification: String,
    val rawCapabilityAmount: String,
) {
    override fun toString(): String = "ProcurementCompanyReportRawRow(sourceRowNumber=$sourceRowNumber, raw=[REDACTED])"
}

/** batch parser가 외부 응답에 안전한 error code와 고정 메시지를 전달하는 내부 예외다. */
class ProcurementCompanyReportParsingException(
    val errorCode: ProcurementCompanyReportErrorCode,
    val failureCode: String,
    override val message: String,
) : RuntimeException(message)
