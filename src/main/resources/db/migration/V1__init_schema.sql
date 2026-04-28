CREATE TABLE roles (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(50) NOT NULL UNIQUE,
    description VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ
);

CREATE TABLE industries (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(50) NOT NULL,
    parent_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_industries_parent FOREIGN KEY (parent_id) REFERENCES industries(id)
);

CREATE TABLE companies (
    id BIGSERIAL PRIMARY KEY,
    type VARCHAR(20) NOT NULL,
    company_name VARCHAR(50) NOT NULL,
    business_number VARCHAR(10) NOT NULL UNIQUE,
    representative_name VARCHAR(20) NOT NULL,
    logo_url VARCHAR(255),
    zip_code VARCHAR(10),
    base_address VARCHAR(255),
    detail_address VARCHAR(255),
    employee_scale VARCHAR(30),
    established_year INTEGER,
    website VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ
);

CREATE TABLE company_industries (
    id BIGSERIAL PRIMARY KEY,
    company_id BIGINT NOT NULL,
    industry_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_ci_company FOREIGN KEY (company_id) REFERENCES companies(id),
    CONSTRAINT fk_ci_industry FOREIGN KEY (industry_id) REFERENCES industries(id)
);

CREATE TABLE members (
    id BIGSERIAL PRIMARY KEY,
    company_id BIGINT NOT NULL,
    email VARCHAR(100) NOT NULL UNIQUE,
    password VARCHAR(255) NOT NULL,
    profile_image_url VARCHAR(255),
    name VARCHAR(20) NOT NULL,
    job_title VARCHAR(30),
    department VARCHAR(30),
    phone VARCHAR(20) NOT NULL,
    office_phone VARCHAR(20),
    email_verified BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(20) NOT NULL,
    two_factor_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_members_company FOREIGN KEY (company_id) REFERENCES companies(id)
);

CREATE TABLE member_roles (
    id BIGSERIAL PRIMARY KEY,
    member_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_member_roles_member FOREIGN KEY (member_id) REFERENCES members(id),
    CONSTRAINT fk_member_roles_role FOREIGN KEY (role_id) REFERENCES roles(id)
);
