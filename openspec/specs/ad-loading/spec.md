# ad-loading Specification

## Purpose
Daily load of rental and sale ads from the sources (realitica, estitor) into the DB, and a weekly
cleanup of outdated ads.

## Requirements

### Requirement: Schedule and manual run
The system SHALL run the load every day at 00:00 Montenegro time (Europe/Podgorica) and on
`POST /parse` with an `X-Password` header equal to the DB password. At most one load runs at a time.

#### Scenario: LD-1.1 Nightly run
- **WHEN** it is 00:00 in Europe/Podgorica
- **THEN** the load from all sources starts

#### Scenario: LD-1.2 Manual run
- **WHEN** `/parse` comes with the right `X-Password` and no load is running
- **THEN** the load starts in the background and the answer is `Loader started`

#### Scenario: LD-1.3 Wrong password
- **WHEN** `X-Password` does not match the DB password
- **THEN** the answer is `Wrong password` and nothing starts

#### Scenario: LD-1.4 Load already running
- **WHEN** `/parse` comes or the schedule fires while a load is running
- **THEN** no second load starts (`Loader is already running`)

### Requirement: Sources in parallel and independent
The system SHALL load the sources in parallel; a failure of one source MUST NOT stop the others.

#### Scenario: LD-2.1 Source fails
- **WHEN** the load from one source fails
- **THEN** the error is logged and the other sources finish

### Requirement: Podgorica and Danilovgrad only
The system SHALL load only ads in Podgorica and Danilovgrad (including "Podgorica Okolina" on
realitica), both rentals and sales.

#### Scenario: LD-3.1 Another city
- **WHEN** a source has ads in another city
- **THEN** their searches are not loaded and they do not get into the DB

### Requirement: Only new and changed ads are opened
The system SHALL open an ad's page only if the ad is not in the DB, or its price in the search
results differs from the DB price, or the search shows no price. An ad in the DB with the same
price is marked as seen (`updated` = now) without loading its page.

#### Scenario: LD-4.1 New ad
- **WHEN** an ad from the search is not in the DB
- **THEN** its page is loaded and the ad is saved

#### Scenario: LD-4.2 Same price
- **WHEN** the ad is in the DB and the search price matches
- **THEN** its page is not loaded and its `updated` is refreshed

#### Scenario: LD-4.3 Price changed
- **WHEN** the search price differs from the DB price
- **THEN** its page is loaded and the ad is overwritten

### Requirement: Old ads are not saved
The system SHALL skip ads last modified more than 18 months ago.

#### Scenario: LD-5.1 Ad older than 18 months
- **WHEN** an ad was last modified more than 18 months ago
- **THEN** it is not saved

### Requirement: Weekly cleanup
The system SHALL every Sunday at 18:00 delete ads not seen in a search for over 2 months
(`updated`) if they were modified over 12 months ago or the source confirms the ad is gone.
A page that failed to load MUST NOT count as a removed ad.

#### Scenario: LD-6.1 Ad removed
- **WHEN** an ad was not seen for 2 months and its page loads without the ad
- **THEN** it is deleted from the DB

#### Scenario: LD-6.2 Page failed to load
- **WHEN** the ad's page could not be loaded (network, block)
- **THEN** the ad stays in the DB

#### Scenario: LD-6.3 Ad still in the search
- **WHEN** the ad was seen in a search within the last 2 months
- **THEN** the cleanup does not check it
