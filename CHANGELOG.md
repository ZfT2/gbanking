# Changelog

All notable changes to this project will be documented in this file.

## [Unreleased]

## [0.12.3] - 2026-12-18

### Added
- Allow cancelling the current FinTS operation
- Show approximate data timestamp in footer
- Add reusable frontend input validation
- Add reader-aware fallback TAN procedure
- Move user data and add console-free launchers

### Fixed
- Handle direct cancellation of FinTS responses
- Allow ancestor directory aliases during data migration
- Initialize footer data timestamp from last successful retrieval
- Use public hbci4java context API for MT940 imports
- Match Enablebanking purpose cores against imported bookings
- Map Enablebanking recipient IBANs to the correct field
- Limit Enablebanking retrieval to existing booking history
- Keep TAN bootstrap selection consistent during setup
- Preserve structured Enablebanking payment partner data
- Negotiate TAN method during initial bank setup
- Handle SMS TAN during bank access setup

### Tests
- Isolate FinTS transport callbacks from previous tests
- Update DBController API snapshot for commit timestamp

### Build
- Retry release builds after runner allocation failures

### Maintenance
- external libraries minor updates
- release: prepare next development version 0.12.3-SNAPSHOT

## [0.12.2] - 2026-12-12

### Added
- Allow manual FinTS bank access setup

### Fixed
- Import Moneyplex XML without modifying source files

### Changed
- Simplify export file chooser handling

### Maintenance
- release: prepare next development version 0.12.2-SNAPSHOT

## [0.12.1] - 2026-12-11

### Added
- Add default cancellation pattern for order reversals
- Unify cancellation detection for retrieval and imports
- Add shared data directory session markers
- Open existing shared data directories before login

### Fixed
- Skip ambiguous rebooking links during transaction retrieval

### Maintenance
- release: prepare next development version 0.12.1-SNAPSHOT

## [0.12.0] - 2026-12-10

### Added
- Add optional line breaks to booking purpose display
- Allow changing and moving the base data directory
- Remember import and export directories separately by area
- Distinguish transfer and split rule booking sources
- Preserve bank-reported account balance snapshots
- Preserve structured external booking references
- Rules: Support counter accounts in automatic splits
- Refresh account transactions after successful transfers
- Add rule-based automatic split bookings
- Add automatic rebooking rules and shared rule editing
- Reworked and extended category rules configuration page
- Expand security product types with hierarchical categories
- Filter securities by historical holdings and depot
- Add search filters to dedicated depot tabs
- Show security holdings with direct depot navigation
- Add holdings and transaction tabs to depot management
- Convert individual depot deliveries to linked transfers
- Allow overnight accounts as PP settlement accounts
- Reuse existing deliveries for portfolio transfers
- Rebooking tool: Match also portfolio and settlement transactions
- Import PP transaction types and booking sources
- Link settlement bookings and portfolio transactions
- Track account closure dates and review missing bank accounts
- Add compact account grouping separators
- Support cross-field transaction search terms
- Offer chipTAN reader activation during bank access setup
- Review potential duplicates before importing bookings
- Support rights issues and capital reductions
- Support 1:1 security replacements with continuous history
- Store standing order details and prefer bank execution dates

### Fixed
- Recover empty tenant database remnants safely
- Prevent currency changes for accounts with financial data
- Enforce Unicode-consistent category names
- Enforce bank access subtype consistency
- DB: Remove index idx_stockcouponperiod_security
- DB: Prevent cycles in account hierarchies
- DB: Guard account changes on referenced bookings
- Keep split rule buttons within their grid columns
- Preserve historical years in FP3 imports
- Preserve explicit label widths when wrapping dialog text
- Make optional transaction details conditional and editable
- Align account details panel, bank balance and missing-value display
- Align depot settlement running balances with account transactions
- Preserve existing settlement transfers during depot transfers
- Match initial depot deliveries when creating missing transfers
- Expose security identities in depot transfer differences
- Link PP imports to existing settlement bookings
- Import Portfolio Performance fee refunds
- Preserve portfolio history when deleting linked bookings
- Import PP interest charges and retain visible errors
- Moneytransfers: Show all transfer types together with a type column

### Security
- Bound quote responses and isolate invalid callbacks

### Changed
- DB: Finalize baseline data model and historize account limits
- DB: Normalize persisted dates and timestamps
- Store monetary amounts with exact precision
- DB: Store portfolio closure dates only on bank accounts
- DB: Use indexed date ranges for stock cash legs
- DB: Use indexed existence check for import duplicates
- DB: Scope categorization queries to selected bookings and accounts
- DB: Load only relevant latest prices for portfolio positions
- DB: Index account statement queries by account and date
- Separate ruleBooking from ruleCategory assignments
- Rename bookingFee table to bookingAdditionalFee
- Unify file workflows and propagate export failures
- Share PIN task completion and UI control helpers
- Share security identifier lookup with explicit rules
- Resolve database and service dependencies internally
- Share portfolio creation and settlement assignment writes
- Share account transaction persistence across providers
- Deduplicate bank access SQL templates
- Resolve reported Sonar findings
- Remove unused booking category relation
- Normalize allowed TAN mechanisms per bank access
- Store generic quote feeds as relational entities
- Unify bank name lookup for order forms and tables

### Tests
- Stabilize macOS and Windows JavaFX release tests
- Update DBController API snapshot for split transfers
- Remove obsolete performance migration expectations

### Maintenance
- cleanup old partial db migration scripts
- external libraries minor updates
- release: prepare next development version 0.11.2-SNAPSHOT

## [0.11.1] - 2026-10-30

### Fixed
- Retry locked files safely during Windows updates
- Strip whitespace from IBANs when saving payment orders

### Documentation
- Add IBAN and Linux card reader guidance to manuals

### Maintenance
- release: prepare next development version 0.11.1-SNAPSHOT

## [0.11.0] - 2026-10-29

### Fixed
- Check persisted transfer status atomically before submission
- Prevent re-execution of transfers after unclear submission
- Match HBCI accounts strictly by IBAN, number and sub-account
- PayPal: ignore balances in unsupported currencies on retrieval
- Drop empty cause suffix from GBankingException messages
- Validate reversed from/to ranges in rules and transaction filter
- IdTypeLookup: warn on unknown ids and reject non-positive ids
- Update: clean up work files and limit download size
- CSV import: read non-UTF-8 files and support Extra.Charset
- Category rules: match umlauts case-insensitively in regex mode

### Changed
- Remove unreachable null checks in BankMessageService
- Centralize file cleanup, DAO null handling and DB errors
- Centralize GUI converters, cell factories and grids
- Centralize HBCI session failure and interrupt handling
- Consolidate duplicated helper and workflow methods
- Avoid full recipient and booking loads for lookups
- Debounce table filters, cache formatters, bundles and regexes
- CSV analysis: read file once and parse headers only
- PP import/export: batch-load legs and cache lookups
- Duplicate check per amount group, resolve recipients once
- Account list: re-measure updated-at column only on changes
- Stock portfolio: batch-load legs and prices instead of N+1
- Quote retrieval: determine today once per save
- Stock: reuse StockNumericValues for scaled conversions
- Standing order: use numeric day combo instead of label match
- Remove unused category SELECT_ID lookup
- Enums: remove unused forInt and forString lookup methods
- Transaction filter: format German amounts without DecimalFormat
- Transaction list: build filter criteria once per filter run
- Category rules: compile text filters once per rule
- Category rules: load rule names once for unique name generation

### Tests
- Detect lost umlauts at word start and end in message bundles
- Detect characters lost by encoding errors in message bundles
- Cover HBCI status, job, account and error descriptions
- Cover market data fetching, feed validation and parse errors
- Cover PayPal transaction retrieval and error handling
- Cover BankMessageService
- Cover Enablebanking setup, authorization and account selection
- Cover Enablebanking transaction retrieval flows
- Cover account statement retrieval and receipt acknowledgement
- Stabilize date assertions and remove dead test code
- Centralize temporary test database setup

### Maintenance
- Remove 39 unused message keys
- release: prepare next development version 0.10.2-SNAPSHOT

## [0.10.1] - 2026-10-28

### Fixed
- Fill missing BICs when discovering FinTS accounts
- Booking duplicate checker:compare wrapped purpose text consistently

### Maintenance
- release: prepare next development version 0.10.1-SNAPSHOT

## [0.10.0] - 2026-10-23

### Added
- Bank access list: show active flag as check mark or cross
- Booking table: show the number of booking in selected bank account
- Standing order list: show first- and next execution dates
- Enablebanking setup: allow correction of account type in overview
- Rebooking-detection also for matching bookings without recipient

### Fixed
- Export progress: bounded formula and exported booking count
- Detect imported bookings duplicated by online bookings
- DK import: store BIC, '#NV' as empty value without new versions
- Keep transaction count visible when the window is narrowed
- EnableBanking locale-related tests
- Skip saving of bookings without booking- AND value date
- Enablebanking iban and account number assignment in account table

### Changed
- Share GUI helpers for file chooser, tables and dialogs
- Share HBCI, protocol, numeric and stock dialog helpers
- Centralize text, hash and decimal helpers
- Optimize context menu template functions by reducing db queries
- SQL keywords

### Maintenance
- Agents hints
- Institute database: import DK file of 2026-10-16
- Contributing hints
- external libraries minor updates
- add plugin to check for new dependency versions
- release: prepare next development version 0.9.2-SNAPSHOT

## [0.9.1] - 2026-09-22

### Added
- Re-arrange account detail panel to four columns layout

### Fixed
- NullPointerException moneytransfer for bank account(s) without iban
- UpdatedAt date in account detail panel styling

### Documentation
- link developer documentation
- Add developer documentation

### Maintenance
- release: prepare next development version 0.9.1-SNAPSHOT

## [0.9.0] - 2026-09-18

### Added
- allow multiple files selection for moneytransfer import
- improve Money transfer error handling, add status call if unclear
- Money transfer protocol: parse information in (boolean) columns
- Add override option to category rule
- Add category rule template context menu
- Show account balance in money transfer forms
- Portfolio management: file formats, add view for all instruments
- Portfolio management: add quote providers
- Portfolio management: add GUIs and file imports
- Portfolio management: add database model

### Documentation
- Updated program documentation regarding new features

### Maintenance
- release: prepare next development version 0.8.1-SNAPSHOT

## [0.8.0] - 2026-09-14

### Changed
- Sonarqube findings and SpotBugs warnings

### Maintenance
- release: prepare next development version 0.7.1-SNAPSHOT

## [0.7.0] - 2026-09-11

### Added
- Interpret years two digit years >= 90 as the 1990s
- Add bankname validation dialog for file imports
- show exact time in account list after retrieval of bookings
- add central navigation buttons
- add view to institute db to get only single result per institute
- search trough more recipient fields in transaction filter

### Fixed
- Avoid duplicate bookings for file imports after online bookings
- JUnit Test for institute view
- Add re-autorisation for enablebanking to retrieve older bookings
- Retrieve more data from enablebaning connector, account naming
- Handle account number separate, use not as iban fallback anymore
- Do not reload (empty) tenant if dialog cancel button is pressed

### Build
- Extend build / ci to create also beta releases

### Maintenance
- release: prepare next development version 0.6.1-SNAPSHOT

### Other
- Add validity dates to institute entries

## [0.6.0] - 2026-09-07

### Added
- add additional source to institute bank list database

### Fixed
- institute.db stateTyp setting and fix dk import
- sanitize HBCI logs + remove ineffective prenotification workarounds

### Changed
- New database persistence mapping model

### Maintenance
- release: prepare next development version 0.5.1-SNAPSHOT

## [0.5.0] - 2026-08-31

### Added
- Sepa instant status inquiry
- Optical IBAN validation at moneytransfer forms
- Add withEmptyAccounts option to settings for XML converter
- show number of items on All Accounts and All Bookings pages

### Fixed
- JUnit Test
- try to fix prenotification booking retrival
- normalize BIC for bank name lookup

### Changed
- JUnit Tests test data centralisation
- Dialogs code

### Maintenance
- release: prepare next development version 0.4.1-SNAPSHOT

## [0.4.0] - 2026-08-26

### Added
- Import filters for CSV import data
- add SEPA XML format import / export

### Fixed
- Set product version in FinTS messages
- In-place Update:
- Avoid unnecessary instute.db changes
- BankAccess Sparkasse if account type is not set.

### Changed
- Foreign currency handling and persisting

### Maintenance
- external libraries minor updates
- release: prepare next development version 0.3.1-SNAPSHOT

## [0.3.0] - 2026-08-20

### Added
- add enablebanking PSD2 provider
- add institute import source: reachable-payment-service-providers

### Fixed
- use JavaFxTestSupport.runFx(...) in JUnit Test to fix build
- Recipient Bank name enrichment during file import
- Synchronize institute imports to avoid blocking main window.
- Keep comments in properties files if modified by program

### Maintenance
- release: prepare next development version 0.2.1-SNAPSHOT

## [0.2.0] - 2026-08-19

### Added
- PayPal account assignment

### Changed
- Services refactoring

### Maintenance
- release: prepare next development version 0.1.1-SNAPSHOT

## [0.1.0] - 2026-07-31

### Other
- inital commit
- Initial commit

## [0.14.6] - 2026-07-29

### Added
- Show processes duration
- Add category analysis
- Updated documentation
- save properties also to DB and sync
- PayPal integration (SOAP)
- Setting to encrypt account statements
- Generate diagnostics package
- select box in header so select all table entries
- store / restore backups in program
- add institute overview directory

### Fixed
- DB missing field and booking N+1 error
- SpotBugs Issues
- SonarQube Issues
- remove unused imports
- Icon
- Bank messages activation
- Recipient and institute.db handling
- copy institute.db to custom data directory if needed
- copy institute.db to packages

### Changed
- GUI Layout templates
- Rebooking handling
- remove unused code
- PIN clearing
- Text utils
- Helper for FP3- and MT940-exports
- Cross account resolving
- Wrong PIN detection
- Institute import

### Maintenance
- AGENTS.md
- release: prepare next development version 0.14.6-SNAPSHOT

## [0.14.5] - 2026-07-18

### Fixed
- institute.db

### Changed
- MoneyTransferArchiveStatus

### Maintenance
- release: prepare next development version 0.14.5-SNAPSHOT

## [0.14.4] - 2026-07-17

### Added
- add bank messages download
- Add demo tenant and adjust demo data
- Results dialog for open tasks page
- Save account retrieval results
- New overview page for open tasks
- Introduce database and backup encrytion

### Fixed
- Better progress indication on import
- Do not use only accountNumber as Recipient Identifier
- Adjust column widths
- Add SQLLite PRAGMA quick_check and PRAGMA integrity_check
- abort on wrong pin also when executing from open actions site
- Bookings count during import

### Changed
- environment-specific properties

### Maintenance
- release: prepare next development version 0.14.4-SNAPSHOT

## [0.14.3] - 2026-07-15

### Added
- Support standing order transfers deletion and change on bank side
- localize enums and german texts
- add keyboard shortcuts
- add note to booking
- persist gui layout state
- add detail filter for transactions
- standingorder transfers history

### Fixed
- move institute.db
- better error handling for db errors
- complete bank names for import recipients

### Changed
- tenant related data and include account docs in backups
- db transaction handling completeness
- Running action handling
- Introduce db transactions

### Maintenance
- release: prepare next development version 0.14.3-SNAPSHOT

## [0.14.2] - 2026-07-13

### Added
- add new accounts manally
- allow value copy from form fields
- add creditcard CSV import
- improved HBCI status dialog

### Fixed
- grey out unavailable moneytransfer types
- ci build
- Sonarqube Findings

### Changed
- Booking model in code

### Maintenance
- release: prepare next development version 0.14.2-SNAPSHOT

## [0.14.1] - 2026-07-09

### Added
- add account statement download

### Maintenance
- fixed and reactivated old JUnit Tests
- release: prepare next development version 0.14.1-SNAPSHOT

## [0.14.0] - 2026-07-08

### Added
- category rule enhancement
- add filter option to show only online accounts
- sort recipient list by orders usage: JUnit-Tests
- sort recipient list by orders usage

### Fixed
- tenant deletion before first program start
- log4j shutdown error

### Maintenance
- release: prepare next development version 0.13.2-SNAPSHOT

## [0.13.1] - 2026-07-06

### Fixed
- Update status bar
- constraint error on category deletion

### Maintenance
- release: prepare next development version 0.13.1-SNAPSHOT

## [0.13.0] - 2026-07-03

### Added
- add isDefault column for recipient
- add createdAt column for bankAccount.
- add and remove manual categories to/from bookings
- progress bar for program update download

### Fixed
- Sonar findings
- add bank name from institute db lookup for online transactions
- add institute.db to packages that bankName lookup works in program

### Changed
- better code readability

### Maintenance
- release: prepare next development version 0.11.3-SNAPSHOT

## [0.11.2] - 2026-07-02

### Added
- add context menu to remove rebooking join on booking(s)
- extend moneytransfer import/export for optional protocol
- add optical TAN methods

### Fixed
- Tenant test run on GitHub build
- avoid rebookings on same account if referenced in import data
- extend job for prenotification bookings
- Skip account booking polling if wrong pin is entered.
- general Sonarqube findings
- TenantLock Sonarqube findings
- min. width for amount column

### Maintenance
- automatic build on GitHub after commit
- release: prepare next development version 0.11.2-SNAPSHOT
- fix DB Controller singletons
- release: prepare next development version 0.11.1-SNAPSHOT

## [0.7.1] - 2026-06-03

### Added
- add logging configuration for gbanking and hbci4java

### Fixed
- Typo in AccountState enum
- TAN procedures handling
- start scripts have to use program dir to find properties etc.

### Maintenance
- release: prepare next development version 0.7.1-SNAPSHOT

