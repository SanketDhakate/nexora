ALTER TABLE usage_records ALTER COLUMN project_id SET NOT NULL;
CREATE UNIQUE INDEX usage_records_uq ON usage_records (organization_id, project_id, metric, period_start);
