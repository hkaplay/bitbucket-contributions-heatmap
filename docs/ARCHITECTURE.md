# Architecture

```
push / PR event ──► IndexEventListener ──► queue (single thread) ─┐
startup, 03:00, "Reindex" ──► IndexJobs ──────────────────────────┼─► Indexer ─► ContributionStore ─► Active Objects
                                                                  ┘                                      │
browser ──► ContributionsServlet (Soy skeleton) ──► REST ──► ContributionQuery (permission filter) ◄─────┘
```

| Package | Contents |
|---|---|
| `model` | Active Objects entities |
| `index` | `Indexer` (reads from Bitbucket services), `ContributionStore` (all writes), `IndexJobs` (scheduling), `IndexEventListener`, `ReviewRules` |
| `query` | `ContributionQuery`: permission-filtered reads |
| `rest` | `/rest/contributions/1.0` endpoints |
| `web` | Skeletons and texts of the three pages |
| `admin` | `ContributionSettings` |
| `util` | `DateRange` (time zone), `IdentityResolver` (author matching) |
| `frontend/` | `stats.js` (pure calculations), `common.js`, `profile.js`, `settings.js` |

## Data model

Raw events are stored and totals are calculated at query time; this is the only way to keep the permission filter correct.

| Table | Unique key |
|---|---|
| `ContribCommit` | `commitId` |
| `ContribPullRequest` | `repositoryId`, `pullRequestId` |
| `ContribReview` | `repositoryId`, `pullRequestId`, `userId`, `day` |
| `ContribRepoState` | `repositoryId` |
| `ContribUserAlias` | `email` |

Writes are idempotent. If a listener and a job write the same row at the same time, the unique index rejects one of them and that operation is retried.

## Indexing

- **Full scan** (repositories with `backfillDone = false`): the default branch, then commits that are not on the default branch
  from other branches changed in the last 400 days (in groups of 50 tips). Commits are processed page by page; the walk stops after
  200 consecutive old commits. Then PRs updated in the last 400 days; the commits of merged PRs are also stored, so branches
  deleted after a squash are not lost.
- **Reconciliation** (completed repositories): only branches whose tip is not in the index, and PRs updated in the last 2 days.
  This is used instead of "pushes of the last 2 days" because Bitbucket has no public Java API for push history.
- **Forks** are processed after all source repositories have finished; a shared commit is attributed to the source repository.
- An error in one repository affects only that repository: it is written to `lastError` and the repository is rescanned from scratch
  in the next run. An interrupted run resumes with the repositories that were not completed.
- The event queue is held in memory. Anything lost in a restart is picked up by the reconciliation at startup.
- Reviews are stored as local days. The time zone the index was built with is recorded; if the setting or the server's time zone
  has changed, review days are deleted and recalculated.
- Records are not deleted when a repository or branch is deleted.

## Permission model

In each request, `PermissionService.isRepositoryAccessible` is asked once for every repository encountered, and the answer is kept
only for that request. There is no cache across requests: revoked access takes effect on the next request, and response times are
far enough below the target that a cache was not needed. A deleted repository is not accessible, so it is hidden automatically.

As a consequence, because a shared commit is attributed to the source repository, someone who can only read the fork does not see that commit.

`/admin/*` requires a system administrator. Aliases can be changed by the user themselves or by a system administrator.
Because the REST v2 XSRF filter does not check POST requests without a body, `/admin/reindex` additionally requires the `X-Atlassian-Token: no-check` header.

## Interface decisions

- **Streak, threshold and summary calculations** live in `stats.js`; changing the filter does not call the server. This is why they are tested with `node --test` rather than JUnit.
- **Language:** the interface is English. `ContributionsServlet` provides the page texts and picks a
  `contributions_xx.properties` file if one exists for the browser's language, so a translation only needs that file. Bitbucket's own
  i18n is used only for menu names: it ignores such a file unless the matching language pack is installed.
- Colors are Atlassian design tokens; there is no charting library.
