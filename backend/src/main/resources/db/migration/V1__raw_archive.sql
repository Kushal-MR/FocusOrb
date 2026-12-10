-- A device identifies the phone that sent a batch and holds its revocable credential hash.
CREATE TABLE device (
    id bigint GENERATED ALWAYS AS IDENTITY CONSTRAINT pk_device PRIMARY KEY,
    name text CONSTRAINT nn_device_name NOT NULL,
    token_hash bytea CONSTRAINT nn_device_token_hash NOT NULL CONSTRAINT uq_device_token_hash UNIQUE,
    created_at timestamptz CONSTRAINT nn_device_created_at NOT NULL DEFAULT now(),
    revoked_at timestamptz
);

-- One receipt per upload ties raw rows to their sender across retries.
CREATE TABLE upload_batch (
    batch_id uuid CONSTRAINT pk_upload_batch PRIMARY KEY,
    device_id bigint CONSTRAINT nn_upload_batch_device_id NOT NULL CONSTRAINT fk_upload_batch_device REFERENCES device (id),
    payload_sha256 bytea CONSTRAINT nn_upload_batch_payload_sha256 NOT NULL,
    item_count integer CONSTRAINT nn_upload_batch_item_count NOT NULL,
    received_at timestamptz CONSTRAINT nn_upload_batch_received_at NOT NULL DEFAULT now()
);

-- A raw sleep session can be revised or deleted by Health Connect.
CREATE TABLE hc_sleep_session (
    hc_id text CONSTRAINT pk_hc_sleep_session PRIMARY KEY,
    start_time timestamptz CONSTRAINT nn_sleep_start_time NOT NULL,
    end_time timestamptz CONSTRAINT nn_sleep_end_time NOT NULL,
    start_zone_offset_s integer CONSTRAINT ck_sleep_start_offset CHECK (start_zone_offset_s BETWEEN -64800 AND 64800),
    end_zone_offset_s integer CONSTRAINT ck_sleep_end_offset CHECK (end_zone_offset_s BETWEEN -64800 AND 64800),
    stages jsonb,
    data_origin text CONSTRAINT nn_sleep_data_origin NOT NULL,
    hc_last_modified timestamptz CONSTRAINT nn_sleep_hc_last_modified NOT NULL,
    deleted_at timestamptz,
    batch_id uuid CONSTRAINT nn_sleep_batch_id NOT NULL CONSTRAINT fk_sleep_batch REFERENCES upload_batch (batch_id),
    first_seen_at timestamptz CONSTRAINT nn_sleep_first_seen_at NOT NULL,
    updated_at timestamptz CONSTRAINT nn_sleep_updated_at NOT NULL,
    CONSTRAINT ck_sleep_interval CHECK (end_time > start_time)
);

-- A mutable raw Health Connect record holds the version shared by its samples.
CREATE TABLE hc_heart_rate_record (
    hc_id text CONSTRAINT pk_hc_heart_rate_record PRIMARY KEY,
    start_time timestamptz CONSTRAINT nn_hr_record_start_time NOT NULL,
    end_time timestamptz CONSTRAINT nn_hr_record_end_time NOT NULL,
    start_zone_offset_s integer CONSTRAINT ck_hr_record_start_offset CHECK (start_zone_offset_s BETWEEN -64800 AND 64800),
    end_zone_offset_s integer CONSTRAINT ck_hr_record_end_offset CHECK (end_zone_offset_s BETWEEN -64800 AND 64800),
    data_origin text CONSTRAINT nn_hr_record_data_origin NOT NULL,
    hc_last_modified timestamptz CONSTRAINT nn_hr_record_hc_last_modified NOT NULL,
    deleted_at timestamptz,
    batch_id uuid CONSTRAINT nn_hr_record_batch_id NOT NULL CONSTRAINT fk_hr_record_batch REFERENCES upload_batch (batch_id),
    first_seen_at timestamptz CONSTRAINT nn_hr_record_first_seen_at NOT NULL,
    updated_at timestamptz CONSTRAINT nn_hr_record_updated_at NOT NULL,
    -- >= not >: OHealth writes one sample per record, so start and end can be the same instant.
    CONSTRAINT ck_hr_record_interval CHECK (end_time >= start_time)
);

-- Raw pulse measurements belong to one version of their mutable parent record.
CREATE TABLE hc_heart_rate_sample (
    hc_id text CONSTRAINT fk_hr_sample_record REFERENCES hc_heart_rate_record (hc_id) ON DELETE CASCADE,
    sample_time timestamptz,
    bpm smallint CONSTRAINT nn_hr_sample_bpm NOT NULL CONSTRAINT ck_hr_sample_bpm CHECK (bpm BETWEEN 1 AND 300),
    batch_id uuid CONSTRAINT nn_hr_sample_batch_id NOT NULL CONSTRAINT fk_hr_sample_batch REFERENCES upload_batch (batch_id),
    CONSTRAINT pk_hc_heart_rate_sample PRIMARY KEY (hc_id, sample_time)
);

CREATE INDEX ix_hr_sample_time ON hc_heart_rate_sample (sample_time);

CREATE VIEW live_heart_rate_sample AS
SELECT s.*
FROM hc_heart_rate_sample s
JOIN hc_heart_rate_record r ON r.hc_id = s.hc_id
WHERE r.deleted_at IS NULL;

-- Health Connect can revise or delete a raw resting pulse observation.
CREATE TABLE hc_resting_heart_rate (
    hc_id text CONSTRAINT pk_hc_resting_heart_rate PRIMARY KEY,
    time timestamptz CONSTRAINT nn_resting_hr_time NOT NULL,
    zone_offset_s integer CONSTRAINT ck_resting_hr_offset CHECK (zone_offset_s BETWEEN -64800 AND 64800),
    bpm smallint CONSTRAINT nn_resting_hr_bpm NOT NULL CONSTRAINT ck_resting_hr_bpm CHECK (bpm BETWEEN 1 AND 300),
    data_origin text CONSTRAINT nn_resting_hr_data_origin NOT NULL,
    hc_last_modified timestamptz CONSTRAINT nn_resting_hr_hc_last_modified NOT NULL,
    deleted_at timestamptz,
    batch_id uuid CONSTRAINT nn_resting_hr_batch_id NOT NULL CONSTRAINT fk_resting_hr_batch REFERENCES upload_batch (batch_id),
    first_seen_at timestamptz CONSTRAINT nn_resting_hr_first_seen_at NOT NULL,
    updated_at timestamptz CONSTRAINT nn_resting_hr_updated_at NOT NULL
);

-- A permanent deletion notice can arrive before its raw Health Connect record.
CREATE TABLE hc_tombstone (
    hc_id text CONSTRAINT pk_hc_tombstone PRIMARY KEY,
    record_type text CONSTRAINT nn_hc_tombstone_record_type NOT NULL CONSTRAINT ck_tombstone_record_type CHECK (record_type IN ('sleep', 'heart_rate', 'resting_heart_rate')),
    observed_at timestamptz CONSTRAINT nn_hc_tombstone_observed_at NOT NULL,
    batch_id uuid CONSTRAINT nn_hc_tombstone_batch_id NOT NULL CONSTRAINT fk_tombstone_batch REFERENCES upload_batch (batch_id)
);

-- Each gap records a re-read window in which token expiry may have hidden deletions.
CREATE TABLE sync_gap (
    id bigint GENERATED ALWAYS AS IDENTITY CONSTRAINT pk_sync_gap PRIMARY KEY,
    record_type text CONSTRAINT nn_sync_gap_record_type NOT NULL CONSTRAINT ck_sync_gap_record_type CHECK (record_type IN ('sleep', 'heart_rate', 'resting_heart_rate')),
    window_start timestamptz CONSTRAINT nn_sync_gap_window_start NOT NULL,
    window_end timestamptz CONSTRAINT nn_sync_gap_window_end NOT NULL,
    created_at timestamptz CONSTRAINT nn_sync_gap_created_at NOT NULL DEFAULT now(),
    batch_id uuid CONSTRAINT nn_sync_gap_batch_id NOT NULL CONSTRAINT fk_sync_gap_batch REFERENCES upload_batch (batch_id)
);

-- Our devices upload a focus session once it ends, making its contents immutable.
CREATE TABLE focus_session (
    session_id uuid CONSTRAINT pk_focus_session PRIMARY KEY,
    started_at timestamptz CONSTRAINT nn_focus_started_at NOT NULL,
    ended_at timestamptz CONSTRAINT nn_focus_ended_at NOT NULL,
    zone_offset_s integer CONSTRAINT nn_focus_zone_offset_s NOT NULL CONSTRAINT ck_focus_offset CHECK (zone_offset_s BETWEEN -64800 AND 64800),
    planned_minutes integer CONSTRAINT nn_focus_planned_minutes NOT NULL CONSTRAINT ck_focus_planned_minutes CHECK (planned_minutes > 0),
    outcome text CONSTRAINT nn_focus_outcome NOT NULL CONSTRAINT ck_focus_outcome CHECK (outcome IN ('completed', 'shattered', 'cancelled', 'expired', 'unfinished')),
    distractions integer CONSTRAINT nn_focus_distractions NOT NULL DEFAULT 0 CONSTRAINT ck_focus_distractions CHECK (distractions >= 0),
    distractions_per_app jsonb CONSTRAINT nn_focus_distractions_per_app NOT NULL DEFAULT '{}',
    started_by text CONSTRAINT nn_focus_started_by NOT NULL CONSTRAINT ck_focus_started_by CHECK (started_by IN ('watch', 'phone', 'nfc')),
    batch_id uuid CONSTRAINT nn_focus_batch_id NOT NULL CONSTRAINT fk_focus_batch REFERENCES upload_batch (batch_id),
    updated_at timestamptz CONSTRAINT nn_focus_updated_at NOT NULL DEFAULT now(),
    CONSTRAINT ck_focus_interval CHECK (ended_at >= started_at)
);

-- Each immutable NFC tap keeps its client UUID so a retry counts only once.
CREATE TABLE tap_event (
    event_id uuid CONSTRAINT pk_tap_event PRIMARY KEY,
    action text CONSTRAINT nn_tap_action NOT NULL CONSTRAINT ck_tap_action CHECK (action IN ('water', 'focus_toggle')),
    tag_id text CONSTRAINT nn_tap_tag_id NOT NULL,
    tapped_at timestamptz CONSTRAINT nn_tap_tapped_at NOT NULL,
    zone_offset_s integer CONSTRAINT nn_tap_zone_offset_s NOT NULL CONSTRAINT ck_tap_offset CHECK (zone_offset_s BETWEEN -64800 AND 64800),
    source text CONSTRAINT nn_tap_source NOT NULL CONSTRAINT ck_tap_source CHECK (source IN ('phone', 'watch')),
    batch_id uuid CONSTRAINT nn_tap_batch_id NOT NULL CONSTRAINT fk_tap_batch REFERENCES upload_batch (batch_id),
    received_at timestamptz CONSTRAINT nn_tap_received_at NOT NULL DEFAULT now()
);
