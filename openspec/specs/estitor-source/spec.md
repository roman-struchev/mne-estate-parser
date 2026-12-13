# estitor-source Specification

## Purpose
Loading ads from estitor.com (behind Cloudflare) through a browser.

## Requirements

### Requirement: Search by cities
The system SHALL load the searches `/me-en/real-estates/purpose-{rent,sale}/city-{city}` for the
cities in `estitor.cities` (default podgorica, danilovgrad), paging `/page-N` until a page without
cards or a redirect. The ad's price comes from the search page's JSON-LD `Offer`.

#### Scenario: ES-1.1 End of results
- **WHEN** `/page-N` answers 404 or has no cards
- **THEN** paging of that search stops

#### Scenario: ES-1.2 Price from JSON-LD
- **WHEN** the search page has an `Offer` with the ad's url and price
- **THEN** the ad's search price is taken from it

### Requirement: Ad attributes
The system SHALL take the attributes from the ad page's JSON-LD `RealEstateListing`. A page without
`RealEstateListing` (404 included) means the ad is gone.

#### Scenario: ES-2.1 Ad removed
- **WHEN** the ad page is "Page Not Found"
- **THEN** the ad counts as removed (for the cleanup)

### Requirement: Cloudflare
The system SHALL pass the Cloudflare check by opening the page in the browser. If Cloudflare denies
the IP ("Access denied"), the page MUST count as not loaded, with no retries and no attempt to get
around the block.

#### Scenario: ES-3.1 IP blocked
- **WHEN** Cloudflare answers "Access denied"
- **THEN** the page is not loaded, an error is logged and nothing is deleted

#### Scenario: ES-3.2 Check does not pass by itself
- **WHEN** the Cloudflare check is still shown 30 s after opening the page (escalated, interactive)
- **THEN** the estitor load stops for this run; the browser is not restarted to get a fresh session
