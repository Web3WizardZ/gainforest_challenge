-- Ecocert Archival Pipeline Database Schema
-- GainForest Backend Challenge 2025

-- Drop existing tables if they exist (for clean setup)
DROP TABLE IF EXISTS archived_links CASCADE;
DROP TABLE IF EXISTS ecocert_processing_log CASCADE;
DROP TABLE IF EXISTS archival_failures CASCADE;

-- Create the main table for storing archived links
CREATE TABLE archived_links (
    id SERIAL PRIMARY KEY,
    ecocert_id VARCHAR(200) NOT NULL,
    original_url TEXT NOT NULL,
    ipfs_cid VARCHAR(100) NOT NULL,
    content_type VARCHAR(100),
    file_name VARCHAR(255),
    archived_at TIMESTAMP DEFAULT NOW(),
    CONSTRAINT unique_ecocert_url UNIQUE(ecocert_id, original_url)
);

-- Create indexes for performance
CREATE INDEX idx_archived_links_ecocert ON archived_links(ecocert_id);
CREATE INDEX idx_archived_links_ipfs_cid ON archived_links(ipfs_cid);
CREATE INDEX idx_archived_links_archived_at ON archived_links(archived_at);

-- Create a table for tracking ecocerts processing status
CREATE TABLE ecocert_processing_log (
    id SERIAL PRIMARY KEY,
    ecocert_id VARCHAR(200) NOT NULL UNIQUE,
    processed_at TIMESTAMP DEFAULT NOW(),
    links_found INTEGER DEFAULT 0,
    links_archived INTEGER DEFAULT 0,
    links_failed INTEGER DEFAULT 0,
    status VARCHAR(50) DEFAULT 'completed',
    error_message TEXT
);

-- Create index for ecocert processing log
CREATE INDEX idx_ecocert_processing_log_ecocert_id ON ecocert_processing_log(ecocert_id);

-- Create a table for tracking failed downloads/validations
CREATE TABLE archival_failures (
    id SERIAL PRIMARY KEY,
    ecocert_id VARCHAR(200) NOT NULL,
    original_url TEXT NOT NULL,
    failure_reason VARCHAR(100) NOT NULL,
    failure_details TEXT,
    failed_at TIMESTAMP DEFAULT NOW()
);

-- Create index for archival failures
CREATE INDEX idx_archival_failures_ecocert_id ON archival_failures(ecocert_id);
