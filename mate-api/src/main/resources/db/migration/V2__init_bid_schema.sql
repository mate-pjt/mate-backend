CREATE TABLE regions (
    id BIGSERIAL PRIMARY KEY,
    parent_id BIGINT,
    code VARCHAR(20) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    depth INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_regions_parent FOREIGN KEY (parent_id) REFERENCES regions(id)
);

CREATE TABLE bid_notices (
    id BIGSERIAL PRIMARY KEY,
    bid_ntce_no VARCHAR(20) NOT NULL,
    bid_ntce_ord VARCHAR(10) NOT NULL,
    notice_name VARCHAR(500) NOT NULL,
    bid_type VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    bid_begin_date TIMESTAMPTZ,
    bid_end_date TIMESTAMPTZ,
    open_date TIMESTAMPTZ,
    order_agency_name VARCHAR(100),
    demand_agency_name VARCHAR(100),
    ordering_region_id BIGINT,
    ordering_region_name VARCHAR(100),
    budget_amount BIGINT,
    estimated_price BIGINT,
    base_price BIGINT,
    contract_method VARCHAR(30),
    successful_bid_method VARCHAR(100),
    lower_bound_rate NUMERIC(5,3),
    has_a_value BOOLEAN NOT NULL DEFAULT FALSE,
    pure_construction_cost BIGINT,
    is_local_restricted BOOLEAN NOT NULL DEFAULT FALSE,
    is_industry_restricted BOOLEAN NOT NULL DEFAULT FALSE,
    is_site_explanation_required BOOLEAN NOT NULL DEFAULT FALSE,
    is_joint_venture_mandatory BOOLEAN NOT NULL DEFAULT FALSE,
    is_pq_required BOOLEAN NOT NULL DEFAULT FALSE,
    is_performance_record_required BOOLEAN NOT NULL DEFAULT FALSE,
    is_cross_market_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    is_detailed_bid BOOLEAN NOT NULL DEFAULT FALSE,
    bid_method VARCHAR(50),
    joint_venture_method VARCHAR(50),
    notice_url VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_bid_notice_no_ord UNIQUE (bid_ntce_no, bid_ntce_ord),
    CONSTRAINT fk_bid_notices_ordering_region FOREIGN KEY (ordering_region_id) REFERENCES regions(id)
);

CREATE TABLE bid_notice_participation_regions (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    region_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_pr_bid_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_pr_region FOREIGN KEY (region_id) REFERENCES regions(id)
);

CREATE TABLE bid_notice_industries (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    industry_id BIGINT NOT NULL,
    is_main BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_i_bid_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_i_industry FOREIGN KEY (industry_id) REFERENCES industries(id)
);

CREATE TABLE bid_notice_attachments (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    file_name VARCHAR(200) NOT NULL,
    file_url VARCHAR(1000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_a_bid_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id)
);

CREATE INDEX idx_bid_notices_bid_ntce_no ON bid_notices(bid_ntce_no);
CREATE INDEX idx_bid_notices_status ON bid_notices(status);
CREATE INDEX idx_bid_notices_bid_end_date ON bid_notices(bid_end_date);
CREATE INDEX idx_bn_pr_bid_notice_id ON bid_notice_participation_regions(bid_notice_id);
CREATE INDEX idx_bn_i_bid_notice_id ON bid_notice_industries(bid_notice_id);
