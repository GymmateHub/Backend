-- POS records the acting user, not a staff profile.
--
-- PosController stores the authenticated user's id in pos_sales.staff_id and
-- pos_cash_drawers.opened_by / closed_by, but V4 declared these as foreign keys to
-- staff(id). Gym owners and managers have no staff row, so every sale and cash-drawer
-- operation they performed failed with a foreign-key violation (HTTP 409).
--
-- The columns keep their names and data; only the incorrect constraints are removed.
ALTER TABLE pos_sales DROP CONSTRAINT IF EXISTS fk_pos_sales_staff;
ALTER TABLE pos_cash_drawers DROP CONSTRAINT IF EXISTS fk_pos_cash_drawers_opened_by;
ALTER TABLE pos_cash_drawers DROP CONSTRAINT IF EXISTS fk_pos_cash_drawers_closed_by;
