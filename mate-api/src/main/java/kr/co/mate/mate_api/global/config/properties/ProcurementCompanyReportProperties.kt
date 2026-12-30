package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties

/** UTF-16 TSV 보고서의 실제 stream과 구조에 적용하는 bounded parser 설정이다. */
@ConfigurationProperties("mate.company-profile.report-ingestion")
data class ProcurementCompanyReportProperties(
    val maxFileBytes: Long = 128L * 1024L * 1024L,
    val maxRows: Int = 1_000_000,
    val maxPreambleRecords: Int = 64,
    val maxColumns: Int = 128,
    val maxFieldCharacters: Int = 4_096,
    val maxRecordCharacters: Int = 32_768,
    val batchSize: Int = 500,
) {
    init {
        require(maxFileBytes in 1L..MAX_FILE_BYTES)
        require(maxRows in 1..MAX_ROWS)
        require(maxPreambleRecords in 1..MAX_PREAMBLE_RECORDS)
        require(maxColumns in REQUIRED_COLUMN_COUNT..MAX_COLUMNS)
        require(maxFieldCharacters in 1..MAX_FIELD_CHARACTERS)
        require(maxRecordCharacters in maxFieldCharacters..MAX_RECORD_CHARACTERS)
        require(batchSize in 1..MAX_BATCH_SIZE)
    }

    private companion object {
        const val MAX_FILE_BYTES = 256L * 1024L * 1024L
        const val MAX_ROWS = 1_000_000
        const val MAX_PREAMBLE_RECORDS = 256
        const val REQUIRED_COLUMN_COUNT = 9
        const val MAX_COLUMNS = 512
        const val MAX_FIELD_CHARACTERS = 16_384
        const val MAX_RECORD_CHARACTERS = 131_072
        const val MAX_BATCH_SIZE = 5_000
    }
}
