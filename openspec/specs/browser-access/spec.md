# browser-access Specification

## Purpose
Access to sites behind bot protection through a real Chrome in a Selenium grid, with minimal traffic.

## Requirements

### Requirement: Remote browser
The system SHALL use the Selenium grid from `SELENIDE_REMOTE` (a secret, the address is not in the
repo), and a local Chrome without it. The browser is closed at the end of a load and of a cleanup.

#### Scenario: BR-1.1 Grid set
- **WHEN** `SELENIDE_REMOTE` is set
- **THEN** the Chrome session opens in the grid

### Requirement: Pages through fetch from the tab
The system SHALL navigate only to pass a site's check, and request the site's other pages with
`fetch()` from the open tab of that site (the check cookie goes along, only the HTML is downloaded).

#### Scenario: BR-2.1 Check already passed
- **WHEN** the tab is open on the source site
- **THEN** the next page is loaded with fetch, without navigation

### Requirement: Minimal traffic
The system SHALL not load images, SHALL turn off Chrome's background downloads (component updates,
models, safe browsing, sync) and SHALL block ad and analytics domains.

#### Scenario: BR-3.1 Idle browser
- **WHEN** Chrome is running and opens nothing
- **THEN** it downloads next to nothing (tens of KB, not tens of MB)

### Requirement: Pause between requests
The system SHALL make at most one request to a site per 1–1.5 s for realitica and per 3–4 s for
estitor (faster, Cloudflare escalates its check).

#### Scenario: BR-4.1 Pages in a row
- **WHEN** several pages of one source are loaded
- **THEN** request starts are at least 1 s (realitica) or 3 s (estitor) apart
