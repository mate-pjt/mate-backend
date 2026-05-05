package kr.co.mate.mate_api.domain.bid.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import kr.co.mate.mate_api.global.common.BaseEntity
import org.hibernate.annotations.SQLRestriction

@Entity
@Table(name = "bid_notice_attachments")
@SQLRestriction("deleted_at IS NULL")
class BidNoticeAttachment(
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bid_notice_id", nullable = false)
    val bidNotice: BidNotice,
    @Column(name = "file_name", length = 200, nullable = false)
    val fileName: String,
    @Column(name = "file_url", length = 1000, nullable = false)
    val fileUrl: String,
) : BaseEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null
}
