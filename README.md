# Contributions Heatmap for Bitbucket

Adds a GitHub-style **Contributions** tab to every user profile in Bitbucket Data Center.

![Light theme](docs/images/light-theme.jpg)

| Dark theme | 360 px |
|---|---|
| ![Dark theme](docs/images/dark-theme.jpg) | ![360 px](docs/images/360px.jpg) |

- Daily heatmap of the last 53 weeks; click a day to list its commits, PRs and reviews
- Totals, active days, longest and current streak, busiest day
- All / Commits / PRs / Reviews filter, breakdown by month and by repository
- Viewers only see contributions in repositories **they can read**; there is no anonymous access
- Light and dark themes, keyboard and screen reader support, English interface

It makes no requests to external networks.

## Requirements

Bitbucket Data Center 10.2.x (tested on 10.2.7), Java 21. Download the signed jar from the
[releases page](https://github.com/hkaplay/bitbucket-contributions-heatmap/releases) and follow [docs/INSTALL.md](docs/INSTALL.md).

## Running locally

Only Docker is required; Maven and the JDK run in a container. The tests also use Python 3, Node and git.

```bash
docker/init-env.sh        # .env: random passwords + Atlassian's public test license
docker compose up -d      # PostgreSQL 16 + Bitbucket 10.2.7, http://localhost:7990
docker/mvn.sh package     # target/bitbucket-contributions-1.0.0.jar
docker/deploy.sh          # signs the jar with a local key and uploads it to UPM
python3 docker/seed-demo.py   # optional: one year of sample data (run once)
```

The username is `admin`; the password is `ADMIN_PASSWORD` in `.env`. The test license expires 3 hours after Bitbucket
starts, which disables pushes; `docker compose restart bitbucket` renews it.

## Tests

```bash
docker/mvn.sh test                        # unit tests
node --test src/test/js/stats.test.js     # level thresholds, streaks, months
python3 src/test/integration/run.py       # end to end against the running Bitbucket (~70 s)
```

The end-to-end test briefly disables and re-enables the app and temporarily changes its settings; only run it locally.

## Documentation

[Installation](docs/INSTALL.md) · [Architecture](docs/ARCHITECTURE.md) · [Validation](docs/VALIDATION.md) · [Changelog](CHANGELOG.md)

## License

[MIT](LICENSE)
