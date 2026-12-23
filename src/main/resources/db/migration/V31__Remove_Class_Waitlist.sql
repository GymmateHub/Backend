-- A full session now refuses bookings instead of keeping a waitlist, and nothing promotes a
-- waitlisted booking any more. Close the ones left over, so those members see where they
-- stand and can book again if a place opens up.
UPDATE class_bookings
   SET status = 'CANCELLED',
       cancelled_at = now(),
       cancellation_reason = 'The waitlist was removed',
       waitlist_position = NULL
 WHERE status = 'WAITLISTED';
