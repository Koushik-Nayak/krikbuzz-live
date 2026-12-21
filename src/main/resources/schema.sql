CREATE TABLE IF NOT EXISTS balls (
    seq BIGINT PRIMARY KEY,
    match_id VARCHAR(50) NOT NULL DEFAULT 'demo',
    match_no INT NOT NULL,
    innings INT NOT NULL,
    over_no INT NOT NULL,
    ball_no INT NOT NULL,
    batter VARCHAR(64) NOT NULL,
    bowler VARCHAR(64) NOT NULL,
    runs INT NOT NULL,
    extra VARCHAR(16),
    wicket BOOLEAN NOT NULL,
    total_runs INT NOT NULL,
    wickets INT NOT NULL,
    overs VARCHAR(16) NOT NULL,
    run_rate DOUBLE PRECISION NOT NULL,
    commentary TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_balls_match_seq ON balls (match_id, seq);

CREATE TABLE IF NOT EXISTS match_state (
    match_id VARCHAR(50) PRIMARY KEY,
    seq BIGINT NOT NULL,
    match_no INT NOT NULL,
    innings INT NOT NULL,
    target INT NOT NULL,
    runs INT NOT NULL,
    wickets INT NOT NULL,
    legal_balls INT NOT NULL,
    striker INT NOT NULL,
    non_striker INT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS users (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(32) NOT NULL UNIQUE,
    email VARCHAR(120) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(16) NOT NULL DEFAULT 'fan' CHECK (role IN ('fan', 'admin')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS predictions (
    user_id BIGINT NOT NULL REFERENCES users(id),
    match_no INT NOT NULL,
    innings INT NOT NULL,
    over_no INT NOT NULL,
    bucket INT NOT NULL,
    points INT,
    PRIMARY KEY (user_id, match_no, innings, over_no)
);

-- names are display names, so two fans can share one
ALTER TABLE users DROP CONSTRAINT IF EXISTS users_username_key;
ALTER TABLE users ALTER COLUMN username TYPE VARCHAR(64);

CREATE TABLE IF NOT EXISTS commentary_cache (k VARCHAR(160) PRIMARY KEY, line TEXT NOT NULL);

CREATE TABLE IF NOT EXISTS chat_messages (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id),
    name VARCHAR(64) NOT NULL,
    text VARCHAR(300) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
