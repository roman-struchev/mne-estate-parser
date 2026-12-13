# ads-page Specification

## Purpose
Web page with the list of ads (estate.struchev.com).

## Requirements

### Requirement: Ad list
The system SHALL show on `/` rental ads (`?type=Rental`, default) or sale ads (`?type=Sale`)
modified within the last `app.ads.maxAgeMonths` months, newest first, with filters by city, area,
type and bedrooms.

#### Scenario: AP-1.1 Rentals by default
- **WHEN** `/` is opened without parameters
- **THEN** rental ads of the last 2 months are shown, newest first

#### Scenario: AP-1.2 Sales
- **WHEN** `/?type=Sale` is opened
- **THEN** sale ads are shown

#### Scenario: AP-1.3 Link to the source
- **WHEN** the user clicks a row's link
- **THEN** the ad opens on the source site in a new tab
