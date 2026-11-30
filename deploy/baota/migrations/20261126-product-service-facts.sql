-- Only run on the selected tenant database after backup. Idempotent, no row updates.
SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='service_duration'), 'DO 0',
  'ALTER TABLE product ADD COLUMN service_duration VARCHAR(80) NULL, ALGORITHM=INSTANT');
PREPARE service_facts_ddl FROM @ddl;
EXECUTE service_facts_ddl;
DEALLOCATE PREPARE service_facts_ddl;
SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='service_method'), 'DO 0',
  'ALTER TABLE product ADD COLUMN service_method VARCHAR(160) NULL, ALGORITHM=INSTANT');
PREPARE service_facts_ddl FROM @ddl;
EXECUTE service_facts_ddl;
DEALLOCATE PREPARE service_facts_ddl;
SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='service_notice'), 'DO 0',
  'ALTER TABLE product ADD COLUMN service_notice VARCHAR(300) NULL, ALGORITHM=INSTANT');
PREPARE service_facts_ddl FROM @ddl;
EXECUTE service_facts_ddl;
DEALLOCATE PREPARE service_facts_ddl;
