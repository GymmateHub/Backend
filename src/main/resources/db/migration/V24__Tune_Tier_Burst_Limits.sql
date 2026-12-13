-- Tune per-minute API burst limits per subscription tier so concurrent SPA navigation
-- across staff and member sessions does not trigger false HTTP 429 outages.
UPDATE subscription_tiers
SET api_burst_limit = 600,
    api_requests_per_hour = GREATEST(COALESCE(api_requests_per_hour, 1000), 6000)
WHERE name = 'starter';

UPDATE subscription_tiers
SET api_burst_limit = 1500,
    api_requests_per_hour = GREATEST(COALESCE(api_requests_per_hour, 5000), 15000)
WHERE name = 'professional';

UPDATE subscription_tiers
SET api_burst_limit = 5000
WHERE name = 'enterprise';
