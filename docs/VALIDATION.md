# Validation

Date: 25 December 2026. Environment: Bitbucket 10.2.7 (JDK 21) + PostgreSQL 16 in Docker, version 1.0.0.

## Acceptance test: not done yet

The app's numbers have not yet been compared with the results that the prototype, which applies the same rules, produced on a real server.

## Tests performed

| Test | Result |
|---|---|
| Unit (JUnit 5 + Mockito) | 36/36 |
| Interface calculations (`node --test`) | 6/6 |
| End to end (`src/test/integration/run.py`) | all checks passed |

The end-to-end test creates repositories, branches, forks and PRs in a real Bitbucket and verifies:

- Deduplication (branch, fork, merge, squash), the 400-day limit, and 23:30 UTC being recorded on the next day
- **Permissions:** a commit in a private repository is absent from the totals, repository list and day details of a user without access
- **Idempotency:** reindexing does not change the numbers
- Pushes, PRs and comments are counted immediately; a push missed while the app was disabled is picked up
- Anonymous access, unauthorized admin requests, XSRF and malformed input are rejected
- Adding/removing an alias, exclusions, changing the time zone, and hiding a deleted repository

Also checked by hand: an unsigned upload is rejected and a signed one accepted; the profile tab at 1440 px in the light and dark
themes and at 360 px in the light theme; the account and administration pages in the light theme; the nightly job is scheduled for 03:00 Istanbul time.

## Performance

`calendar` and `repos` respond in ~10 ms for a user with about 1,600 commits (target < 300 ms).

## Not measured

- Initial indexing time and server load at a scale of 200 repositories / 2,000 branches
- The nightly job actually running at 03:00 (the same code was exercised at startup and by manual trigger)
- A cluster with more than one node
