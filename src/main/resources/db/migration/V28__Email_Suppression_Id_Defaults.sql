-- V16 created these tables without a default for id, but the entities leave id generation to the
-- database (see BaseJpaEntity). Every insert failed on the NOT NULL id, so bounces, complaints and
-- unsubscribes were never stored.
ALTER TABLE email_suppressions ALTER COLUMN id SET DEFAULT uuidv7();
ALTER TABLE sns_processed_messages ALTER COLUMN id SET DEFAULT uuidv7();
