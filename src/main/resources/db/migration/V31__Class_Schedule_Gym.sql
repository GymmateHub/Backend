-- A gym's sessions are now found by the session's own gym_id. They were found through the
-- class's category, which hid every session of a class without one. Fill the gym in on any
-- older session that lacks it, so that none drops out of the list.
UPDATE class_schedules cs
   SET gym_id = COALESCE(c.gym_id, cc.gym_id)
  FROM classes c
  LEFT JOIN class_categories cc ON cc.id = c.category_id
 WHERE c.id = cs.class_id
   AND cs.gym_id IS NULL
   AND COALESCE(c.gym_id, cc.gym_id) IS NOT NULL;
