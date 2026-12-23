-- Schedules are now listed by their own gym_id; they used to be found through the class's
-- category. Fill in gym_id where it was never set, first from that category (the gym the
-- session showed under until now), then from the class, so no visible session disappears.
UPDATE class_schedules cs
SET gym_id = cc.gym_id
FROM classes c
JOIN class_categories cc ON cc.id = c.category_id
WHERE cs.gym_id IS NULL
  AND cs.class_id = c.id
  AND cc.gym_id IS NOT NULL;

UPDATE class_schedules cs
SET gym_id = c.gym_id
FROM classes c
WHERE cs.gym_id IS NULL
  AND cs.class_id = c.id
  AND c.gym_id IS NOT NULL;
