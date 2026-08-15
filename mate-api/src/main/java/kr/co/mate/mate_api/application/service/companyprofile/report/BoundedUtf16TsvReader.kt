package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.global.config.properties.ProcurementCompanyReportProperties
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.springframework.stereotype.Component
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackReader
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** BOM으로 확인한 UTF-16 stream을 quoted field를 포함한 bounded TSV logical record로 분리한다. */
@Component
class BoundedUtf16TsvReader(
    private val properties: ProcurementCompanyReportProperties,
) {
    /** field 시작 quote, embedded delimiter와 double-quote escape를 안전한 TSV 수용 범위로 처리한다. */
    fun read(
        input: InputStream,
        consumer: (BoundedTsvRecord) -> Unit,
    ) {
        try {
            val decoder =
                detectCharset(input)
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
            PushbackReader(BufferedReader(InputStreamReader(input, decoder)), 1).use { reader ->
                readRecords(reader, consumer)
            }
        } catch (exception: ProcurementCompanyReportParsingException) {
            throw exception
        } catch (exception: IOException) {
            throw malformed("INVALID_UTF16", "UTF-16 보고서 내용을 해석할 수 없습니다.")
        }
    }

    private fun detectCharset(input: InputStream) =
        when (val bom = (input.read() shl 8) or input.read()) {
            UTF16_BE_BOM -> StandardCharsets.UTF_16BE
            UTF16_LE_BOM -> StandardCharsets.UTF_16LE
            else -> throw malformed("INVALID_UTF16_BOM", "UTF-16 BOM이 필요합니다.")
        }

    private fun readRecords(
        reader: PushbackReader,
        consumer: (BoundedTsvRecord) -> Unit,
    ) {
        var logicalRecordNumber = 1
        var fields = mutableListOf<String>()
        var field = StringBuilder()
        var recordCharacters = 0
        var inQuotes = false
        var afterClosingQuote = false

        fun append(character: Char) {
            field.append(character)
            if (field.length > properties.maxFieldCharacters) {
                throw limit("FIELD_LIMIT_EXCEEDED", "보고서 field 길이 제한을 초과했습니다.")
            }
        }

        fun finishField() {
            fields += field.toString()
            if (fields.size > properties.maxColumns) {
                throw limit("COLUMN_LIMIT_EXCEEDED", "보고서 column 수 제한을 초과했습니다.")
            }
            field = StringBuilder()
        }

        fun finishRecord() {
            finishField()
            consumer(BoundedTsvRecord(logicalRecordNumber, fields.toList()))
            logicalRecordNumber += 1
            fields = mutableListOf()
            field = StringBuilder()
            recordCharacters = 0
        }

        while (true) {
            val read = reader.read()
            if (read < 0) {
                if (inQuotes && !afterClosingQuote) {
                    throw malformed("UNCLOSED_QUOTE", "닫히지 않은 TSV quote가 있습니다.")
                }
                if (field.isNotEmpty() || fields.isNotEmpty() || afterClosingQuote) finishRecord()
                return
            }
            val character = read.toChar()
            recordCharacters += 1
            if (recordCharacters > properties.maxRecordCharacters) {
                throw limit("RECORD_LIMIT_EXCEEDED", "보고서 logical record 길이 제한을 초과했습니다.")
            }

            if (inQuotes) {
                if (afterClosingQuote) {
                    when (character) {
                        '"' -> {
                            append('"')
                            afterClosingQuote = false
                        }

                        '\t' -> {
                            inQuotes = false
                            afterClosingQuote = false
                            finishField()
                        }

                        '\n' -> {
                            inQuotes = false
                            afterClosingQuote = false
                            finishRecord()
                        }

                        '\r' -> {
                            inQuotes = false
                            afterClosingQuote = false
                            consumeOptionalLineFeed(reader)
                            finishRecord()
                        }

                        else -> throw malformed("INVALID_QUOTE_TRAILER", "TSV closing quote 뒤 문자가 올바르지 않습니다.")
                    }
                } else if (character == '"') {
                    afterClosingQuote = true
                } else {
                    append(character)
                }
                continue
            }

            when (character) {
                '"' -> {
                    if (field.isNotEmpty()) {
                        throw malformed("INVALID_QUOTE_POSITION", "TSV quote 위치가 올바르지 않습니다.")
                    }
                    inQuotes = true
                }

                '\t' -> finishField()
                '\n' -> finishRecord()
                '\r' -> {
                    consumeOptionalLineFeed(reader)
                    finishRecord()
                }

                else -> append(character)
            }
        }
    }

    private fun consumeOptionalLineFeed(reader: PushbackReader) {
        val next = reader.read()
        if (next >= 0 && next.toChar() != '\n') reader.unread(next)
    }

    private fun malformed(
        failureCode: String,
        message: String,
    ) = ProcurementCompanyReportParsingException(
        ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT,
        failureCode,
        message,
    )

    private fun limit(
        failureCode: String,
        message: String,
    ) = ProcurementCompanyReportParsingException(
        ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED,
        failureCode,
        message,
    )

    private companion object {
        const val UTF16_BE_BOM = 0xFEFF
        const val UTF16_LE_BOM = 0xFFFE
    }
}

/** embedded newline과 무관한 TSV logical record 번호와 bounded field 목록이다. */
data class BoundedTsvRecord(
    val logicalRecordNumber: Int,
    val fields: List<String>,
)
