-- What a device token may do: upload batches, read data, or both.
-- Tokens issued before this migration keep both rights, so nothing stops working.
-- To narrow one, register the same name again with a scope. That replaces its token.
ALTER TABLE device
    ADD COLUMN scope text CONSTRAINT nn_device_scope NOT NULL DEFAULT 'all'
        CONSTRAINT ck_device_scope CHECK (scope IN ('all', 'upload', 'read'));

-- From now on, every new token must say what it is for.
ALTER TABLE device ALTER COLUMN scope DROP DEFAULT;
