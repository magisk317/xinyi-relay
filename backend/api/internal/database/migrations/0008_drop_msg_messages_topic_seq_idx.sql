-- 0008_drop_msg_messages_topic_seq_idx: redundant index cleanup.
--
-- msg_messages declares UNIQUE (topic_id, seq) (see 0007), and PostgreSQL
-- backs that constraint with a B-Tree index over exactly (topic_id, seq).
-- The hand-written msg_messages_topic_seq_idx duplicated it: query plans
-- gain nothing from the second copy while every insert on this append-only
-- hot path pays to maintain both.

DROP INDEX IF EXISTS msg_messages_topic_seq_idx;
