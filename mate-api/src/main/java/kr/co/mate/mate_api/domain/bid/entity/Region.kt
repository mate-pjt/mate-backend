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
@Table(name = "regions")
@SQLRestriction("deleted_at IS NULL")
class Region(
    @Column(name = "code", length = 20, nullable = false, unique = true)
    val code: String,
    @Column(name = "name", length = 100, nullable = false)
    val name: String,
    @Column(name = "depth", nullable = false)
    val depth: Int,
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    val parent: Region? = null,
) : BaseEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null
}
