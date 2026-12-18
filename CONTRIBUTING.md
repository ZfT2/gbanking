# Contributing to GBanking

Thank you for your interest in contributing to **GBanking**!

Contributions are welcome. This document describes how to contribute code,
report issues and propose improvements.

---

# Project Status

⚠ **Alpha Software**

GBanking is currently in **alpha stage**.

The application is **not yet complete and not suitable for production use**.
Breaking changes may occur at any time.

Please avoid using real bank credentials during testing.

---

# How to Contribute

You can contribute in several ways:

- reporting bugs
- suggesting new features
- improving documentation
- submitting pull requests

---

# Reporting Issues

Before opening a new issue please check:

- if the issue already exists
- if it has already been fixed in the current development version

When reporting a bug please include:

- operating system
- Java version
- steps to reproduce the problem
- relevant log output

---

# Development Setup

## Requirements

To build the project locally you need:

- **Java 17 or newer**
- **Maven**
- Git

Verify your Java version:

```
java -version
```

---

## Clone the Repository

```
git clone https://github.com/ZfT2/gbanking.git
cd gbanking
```

---

## Build the Project

```
mvn clean install
```

---

## Continuous Integration

GitHub Actions runs a compile and test check after each push to a branch:

```
xvfb-run -a mvn -B clean test
```

The workflow waits 120 seconds before starting. If another commit is pushed to
the same branch during that window, the older run is canceled and only the newest
commit continues. The test step uses a virtual display for JavaFX and stops after
20 minutes if it does not complete.

---

## Build Platform Distributions

Windows:

```
mvn -Pwindows clean package
```

Linux:

```
mvn -Plinux clean package
```

macOS:

```
mvn -Pmac clean package
```

Distribution archives will be created in:

```
target/
```

---

## Release Tags

Pushing a version tag starts the release workflow. Beta releases use the full
target version followed by `-beta.<number>`:

```
git tag v0.6.1-beta.1
git push origin v0.6.1-beta.1
```

GitHub marks beta versions as prereleases. They do not replace the latest stable
release and do not update the development version or permanent changelog. Publish
the final release from the same version line with a tag such as `v0.6.1`.

Beta suffixes cannot be combined with the `+patch`, `+minor` or `+major` release
increments.

The separate **Monitor release builds** workflow starts once per new tag-based
release, without a recurring schedule. It retries Windows, Linux and macOS package
jobs only when GitHub explicitly reports that no hosted runner could be acquired,
with no assigned runner or build steps. Each platform is limited to six executions
in total, including manual retries. Successful platform builds are reused; actual
build failures and unconfirmed cancellations are not retried.

The observer stops within six hours without cancelling waiting or running release
jobs, so long queues may prevent it from using all five retries. It uses the built-in
`GITHUB_TOKEN` and must exist on the default branch before the release is requested.
Its script tests can be run with `node --test .github/scripts/retry-release.test.cjs`.

---

# Code Style

Please follow these guidelines:

- Follow standard Java naming conventions
- Keep methods short and readable
- Ask before if you want to introduce new dependencies
- Write code comments and commit messages  in **English** (Javadoc, `//` comments, inline comments). This applies to
  production code as well as to test code.

  User-facing text and resource files (`src/main/resources/messages_de.properties`)
  stay German. Test data (names, notes, amounts in test fixtures) may contain umlauts on purpose —
  they exercise the case-insensitive lookup.

- Persist dates as `uuuu-MM-dd` and local timestamps as
  `uuuu-MM-dd'T'HH:mm:ss.SSS`, using `TypeConverter` at persistence boundaries.
  Existing offset-aware timestamps are normalized to UTC and stored with `Z`;
  local timestamps are not reinterpreted as UTC. Finer precision is rounded to
  the nearest millisecond, with half-millisecond ties rounded forward, including
  second/day carry. Application parsing and SQLite checks reject noncanonical
  formats and invalid calendar values. Display and external file formats remain
  separate; these rules apply to the initial schema, not a legacy-data migration.

- Keep tables, views, indexes and triggers usable without application-registered
  SQL functions. Native SQLite checks enforce canonical temporal text
  and exact monetary views use integer/text operations, never floating point.
  Scaled financial integers require `typeof(column) = 'integer'` checks because
  SQLite INTEGER affinity alone also accepts fractional and overflowing values.
  Temporal checks use `column IS date(...)` or `column IS strftime(...)` round
  trips; `IS` rejects invalid non-NULL input while preserving optional NULLs.
  Decimal-text fields use exact `BigDecimal` parsing and numeric validation in
  Java on reads and writes; SQLite retains type, NULL and structural checks.
  Valid alternate forms such as `1.00`, `+1` and `1e2` normalize on the next save.
  External writes can bypass decimal validity, positive-value and bound-order
  rules; affected application reads reject them rather than substituting values.
  Enum IDs are validated against the concrete enum by `IdTypeLookup`; unknown
  nonzero IDs fail with the enum type and ID, while 0 remains "no value".
  SQLite keeps lower-bound checks without duplicating enum upper bounds;
  unsupported IDs written externally are rejected when the application reads them.
  Cash-booking original references live in `bookingExternalReference`, identified
  by booking, origin namespace, reference type and exact case-sensitive value.
  Preserve original text and existing SEPA/instref fields; provider fingerprints
  are not original IDs. Add references idempotently, including on unambiguous
  repeat matches, without changing duplicate decisions or copying references
  to synthetic split/counterbookings. Never impose cross-booking uniqueness.
  Selected bank-reported balances are retained in `bankAccountBalanceSnapshot`
  in account-currency minor units, with source, balance type, nullable original
  bank date and the latest local retrieval timestamp. Coalesce only consecutive
  identical observations per account, never the whole history; preserve A/B/A.
  Persist snapshots atomically with retrieval data, without changing reconciliation.
  Do not fabricate bank dates, backfill from account balances or expire snapshots.
  Category indexes provide trimmed ASCII case-insensitive uniqueness; full
  Unicode normalization and collision checks belong to Java, including updates
  and batches. External edits do not receive those additional Unicode checks.
  Referenced recipient identities remain protected; Unicode-only spelling
  corrections retain the existing spelling when SQLite NOCASE cannot match it.

---

# Logging

The project uses **Log4j2**.

Prefer structured logging instead of `System.out.println`.

Example:

```java
log.info("Loading account {}", accountId);
```

---

# Commit Guidelines

Write clear commit messages.

Example:

```
Add transaction import feature
```

or

```
Fix account list refresh bug
```

Good commits:

- describe **what changed**
- optionally explain **why**

---

# Pull Requests

Steps for contributing code:

1. Fork the repository
2. Create a feature branch
3. Commit your changes
4. Push the branch
5. Open a Pull Request

Example:

```
git checkout -b feature/improve-transaction-import
```

---

# Code Review

Pull requests may receive review feedback.

Please:

- respond to comments
- update your branch if necessary
- keep discussions constructive

---

# License

By contributing to this project you agree that your contributions
will be licensed under the **GNU General Public License v3.0**.

See:

```
LICENSE
```

---

# Thank You

Your contributions help improve the project.
Thank you for your support!
