# realitica-source Specification

## Purpose
Loading ads from realitica.com (behind AWS WAF) through a browser.

## Requirements

### Requirement: Search by cities and areas
The system SHALL walk the city and area tree of `/rentals/Montenegro/`, build rental
(`for=DuziNajam`) and sale (`for=Prodaja`) searches for the allowed cities and page through them
(`cur_page`) until an empty page. Each card gives the ad id and its price (`€1.250` → `1250`).

#### Scenario: RE-1.1 Last page
- **WHEN** a search page has no cards
- **THEN** paging of that search stops

#### Scenario: RE-1.2 Price from the card
- **WHEN** a card shows `€1.250`
- **THEN** the ad's search price is `1250`, as stored in the DB

### Requirement: Ad attributes
The system SHALL take type, district, location, price, bedrooms, living area and `Last Modified`
from `/en/listing/{id}`. A page without attributes means the ad is gone.

#### Scenario: RE-2.1 Ad removed
- **WHEN** the ad page loads but has no attributes
- **THEN** the ad counts as removed (for the cleanup)

### Requirement: WAF check and blocks
The system SHALL pass the AWS WAF JS check by opening the page in the browser, and MUST NOT get
around a CAPTCHA or a CloudFront block page: a CAPTCHA stops the whole realitica load.

#### Scenario: RE-3.1 JS check
- **WHEN** the answer is 202 or the WAF check page
- **THEN** the page is opened in the tab, the check passes by itself and the load goes on

#### Scenario: RE-3.2 CAPTCHA
- **WHEN** WAF shows a CAPTCHA
- **THEN** the realitica load stops and the cleanup deletes nothing

### Requirement: Retries with a growing pause
The system SHALL retry a page up to 5 times on a non-200 answer, pausing 0, 5, 15 and 45 s.

#### Scenario: RE-4.1 Temporary error
- **WHEN** a page answers 503 and the next attempt 200
- **THEN** the page is loaded and the load goes on
