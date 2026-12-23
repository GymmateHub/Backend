-- A class created without a category was given a random category id, and deleting a
-- category left its classes pointing at it. Clear ids that match no category, then let
-- the database keep them real: deleting a category now leaves its classes without one.
UPDATE classes c
SET category_id = NULL
WHERE c.category_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM class_categories cc WHERE cc.id = c.category_id);

ALTER TABLE classes
    ADD CONSTRAINT fk_classes_category
    FOREIGN KEY (category_id) REFERENCES class_categories (id) ON DELETE SET NULL;
