ALTER TABLE tk_history_cache ADD COLUMN last_accessed_at TIMESTAMP WITH TIME ZONE;
UPDATE tk_history_cache SET last_accessed_at = checked_at;
ALTER TABLE tk_history_cache ALTER COLUMN last_accessed_at SET NOT NULL;
