# subscriptions Specification

## Purpose
Daily notifications about new ads for the subscriptions in the settings.

## Requirements

### Requirement: Daily mailing
The system SHALL every day at 05:00 (UTC) send each subscription the ads modified since yesterday
that match its filters (districts, locations with fuzzy matching, types, price, bedrooms, size) to
Telegram and email, grouped by type.

#### Scenario: SU-1.1 Matching ads
- **WHEN** ads matching the subscription appeared within a day
- **THEN** one message with the list goes to its Telegram chats and emails

#### Scenario: SU-1.2 No matches
- **WHEN** no ads match
- **THEN** no message is sent

#### Scenario: SU-1.3 Channel not set up
- **WHEN** the Telegram token or SMTP is not set
- **THEN** that channel is skipped and the others work
