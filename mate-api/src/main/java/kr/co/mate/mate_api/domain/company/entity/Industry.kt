package kr.co.mate.mate_api.domain.company.entity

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
@Table(name = "industries")
@SQLRestriction("deleted_at IS NULL")
class Industry(
    @Column(nullable = false, length = 50)
    val name: String,
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    val parent: Industry? = null,
) : BaseEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null
}
