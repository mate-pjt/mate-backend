package kr.co.mate.mate_api.domain.bid.entity

import com.fasterxml.jackson.databind.JsonNode
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import kr.co.mate.mate_api.global.common.BaseEntity
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.annotations.SQLRestriction
import org.hibernate.type.SqlTypes
import java.time.Clock
import java.time.LocalDateTime

@Entity
@Table(name = "bid_notice_source_payloads")
@SQLRestriction("deleted_at IS NULL")
class BidNoticeSourcePayload(
    @Column(name = "source", length = 30, nullable = false)
    val source: String,
    @Enumerated(EnumType.STRING)
    @Column(name = "operation", length = 100, nullable = false)
    val operation: NaraSourceOperation,
    @Enumerated(EnumType.STRING)
    @Column(name = "collection_mode", length = 30, nullable = false)
    val collectionMode: SourceCollectionMode,
    @Column(name = "request_key", length = 200, nullable = false, unique = true)
    val requestKey: String,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_params", columnDefinition = "jsonb", nullable = false)
    val requestParams: JsonNode,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload_json", columnDefinition = "jsonb", nullable = false)
    val payloadJson: JsonNode,
    @Column(name = "fetched_at", nullable = false)
    val fetchedAt: LocalDateTime,
    @Column(name = "item_count", nullable = false)
    val itemCount: Int = 0,
) : BaseEntity() {
    init {
        if (itemCount < 0) {
            throw invalidInput("itemCount must be zero or positive.")
        }
    }

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 30, nullable = false)
    var status: SourcePayloadStatus = SourcePayloadStatus.RECEIVED
        protected set

    @Column(name = "processed_at")
    var processedAt: LocalDateTime? = null
        protected set

    @Column(name = "error_message", length = 1000)
    var errorMessage: String? = null
        protected set

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null

    fun markProcessed(clock: Clock) {
        status = SourcePayloadStatus.PROCESSED
        processedAt = LocalDateTime.now(clock)
        errorMessage = null
    }

    fun markFailed(message: String) {
        status = SourcePayloadStatus.FAILED
        errorMessage = message.take(ERROR_MESSAGE_MAX_LENGTH)
    }

    companion object {
        private const val ERROR_MESSAGE_MAX_LENGTH = 1000

        private fun invalidInput(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }
}
