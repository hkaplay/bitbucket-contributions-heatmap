#!/usr/bin/env python3
"""End-to-end test against Bitbucket 10.2.7 running in docker compose.

1) Creates repos/branches/forks/PRs while the app is disabled, then enables it: only the backfill can produce the result.
2) Pushes, opens PRs and reviews while the app is enabled: only the listeners can produce the result.
Every run creates its own projects and users and deletes them at the end (KEEP=1 keeps them); it touches no other data.
"""
import base64, datetime as dt, json, os, subprocess, sys, tempfile, time, urllib.error, urllib.parse, urllib.request

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../.."))
ENV = dict(l.rstrip("\n").split("=", 1) for l in open(os.path.join(ROOT, ".env")) if "=" in l)
BASE = "http://localhost:7990"
PLUGIN = "dev.kaplay.bitbucket.bitbucket-contributions"
RUN = format(int(time.time()) % 36**5, "x").upper()
ALICE, BOB = f"alice{RUN.lower()}", f"bob{RUN.lower()}"
MAIN, SECRET = f"M{RUN}", f"S{RUN}"
PASSWORDS = {"admin": ENV["ADMIN_PASSWORD"], ALICE: ENV["TEST_USER_PASSWORD"], BOB: ENV["TEST_USER_PASSWORD"]}
TODAY = dt.datetime.now(dt.timezone(dt.timedelta(hours=3))).date()
failures = []


def call(user, method, path, body=None, ctype="application/json", ok=True, headers=None):
    h = {"Accept": "application/json", "X-Atlassian-Token": "no-check", **(headers or {})}
    if user:
        h["Authorization"] = "Basic " + base64.b64encode(f"{user}:{PASSWORDS[user]}".encode()).decode()
    data = None
    if body is not None:
        data = body.encode() if isinstance(body, str) else json.dumps(body).encode()
        h["Content-Type"] = ctype
    try:
        with urllib.request.urlopen(urllib.request.Request(BASE + path, data, h, method=method)) as r:
            raw, status = r.read(), r.status
    except urllib.error.HTTPError as e:
        raw, status = e.read(), e.code
        if ok:
            raise SystemExit(f"{method} {path.split('?')[0]} -> {status}: {raw[:400]}")
    try:
        parsed = json.loads(raw) if raw else None
    except ValueError:
        parsed = None
    return parsed if ok else (status, parsed)


def check(name, actual, expected):
    good = actual == expected
    print(("  ok   " if good else "  FAIL ") + name + ("" if good else f": expected {expected}, got {actual}"))
    if not good:
        failures.append(name)


def git(cwd, *args, env=None):
    askpass = os.path.join(cwd, "..", "askpass.sh")
    e = {**os.environ, "GIT_ASKPASS": askpass, "GIT_TERMINAL_PROMPT": "0", "TEST_PW": ENV["TEST_USER_PASSWORD"],
         "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_NOSYSTEM": "1", **(env or {})}
    return subprocess.run(["git", "-c", "credential.helper=", *args], cwd=cwd, env=e, check=True, capture_output=True, text=True).stdout.strip()


def day(ago):
    return (TODAY - dt.timedelta(days=ago)).isoformat()


def commit(repo, name, email, ago, message, clock="12:00:00", merge=None):
    when = f"{day(ago)}T{clock}+00:00"
    env = {"GIT_AUTHOR_NAME": name, "GIT_AUTHOR_EMAIL": email, "GIT_AUTHOR_DATE": when,
           "GIT_COMMITTER_NAME": "CI", "GIT_COMMITTER_EMAIL": "ci@example.test", "GIT_COMMITTER_DATE": when}
    if merge:
        git(repo, "merge", "--no-ff", "-m", message, merge, env=env)
    else:
        with open(os.path.join(repo, message.replace(" ", "_") + ".txt"), "w") as f:
            f.write(message)
        git(repo, "add", ".")
        git(repo, "commit", "-m", message + "\n\nbody", env=env)
    return git(repo, "rev-parse", "HEAD")


def clone_url(user, project, repo):
    return f"http://{user}@localhost:7990/scm/{project}/{repo}.git"


def set_plugin(enabled):
    call("admin", "PUT", f"/rest/plugins/1.0/{PLUGIN}-key", {"enabled": enabled}, "application/vnd.atl.plugins.plugin+json")


def calendar(viewer, owner):
    return call(viewer, "GET", f"/rest/contributions/1.0/users/{owner}/calendar")["days"]


def totals(viewer, owner):
    return [sum(c[i] for c in calendar(viewer, owner).values()) for i in range(3)]


def wait(what, condition, seconds=45):
    end = time.time() + seconds
    while time.time() < end:
        if condition():
            return
        time.sleep(0.5)
    print(f"  (timed out: {what})")


def indexed():
    status, body = call("admin", "GET", "/rest/contributions/1.0/admin/status", ok=False)
    return status == 200 and not body["running"] and body["done"] == body["total"]


def pull_request(user, branch, title):
    ref = lambda b: {"id": f"refs/heads/{b}", "repository": {"slug": "app", "project": {"key": MAIN}}}
    return call(user, "POST", f"/rest/api/latest/projects/{MAIN}/repos/app/pull-requests",
                {"title": title, "fromRef": ref(branch), "toRef": ref("main"), "draft": False})


def pr_path(pr, suffix=""):
    return f"/rest/api/latest/projects/{MAIN}/repos/app/pull-requests/{pr['id']}{suffix}"


def comment(user, pr, text, **extra):
    call(user, "POST", pr_path(pr, "/comments"), {"text": text, **extra})


def set_status(user, pr, status):
    call(user, "PUT", pr_path(pr, f"/participants/{user}"), {"status": status, "user": {"name": user}})


def close(user, pr, action, body=None):
    version = call(user, "GET", pr_path(pr))["version"]
    call(user, "POST", pr_path(pr, f"/{action}?version={version}"), body or {})


def seed(tmp):
    for u in (ALICE, BOB):
        form = urllib.parse.urlencode({"name": u, "displayName": u, "emailAddress": f"{u}@example.test",
                                       "password": PASSWORDS[u], "addToDefaultGroup": "true"})
        call("admin", "POST", "/rest/api/latest/admin/users?" + form)
        call("admin", "PUT", f"/rest/api/latest/admin/permissions/users?name={u}&permission=PROJECT_CREATE")
    for key, users in ((MAIN, (ALICE, BOB)), (SECRET, (ALICE,))):
        call("admin", "POST", "/rest/api/latest/projects", {"key": key, "name": key})
        call("admin", "POST", f"/rest/api/latest/projects/{key}/repos", {"name": "app", "defaultBranch": "main"})
        for u in users:
            call("admin", "PUT", f"/rest/api/latest/projects/{key}/permissions/users?name={u}&permission=PROJECT_WRITE")
    call("admin", "POST", f"/rest/api/latest/projects/{MAIN}/repos/app/settings/pull-requests",
         {"mergeConfig": {"defaultStrategy": {"id": "no-ff"}, "strategies": [{"id": "no-ff"}, {"id": "squash"}]}})

    a = f"{ALICE}@example.test"
    app = os.path.join(tmp, "app"); os.mkdir(app)
    git(app, "init", "-b", "main")
    commit(app, "Alice", a, 500, "very old")                                   # outside the 400 days
    commit(app, "Alice", a, 20, "midnight", "23:30:00")                        # the next day in Istanbul
    commit(app, "Alice", a.upper(), 10, "upper case")
    commit(app, "Alice Home", f"{ALICE}.home@example.test", 10, "alias")       # unmatched until the alias is added
    commit(app, "Bob", f"{BOB}@example.test", 9, "bob commit")
    git(app, "checkout", "-b", "merged"); commit(app, "Alice", a, 8, "feature")
    git(app, "checkout", "main"); commit(app, "Alice", a, 8, "merge commit", merge="merged")
    git(app, "checkout", "-b", "side"); commit(app, "Alice", a, 7, "side branch")
    git(app, "checkout", "-b", "squashed", "main"); commit(app, "Alice", a, 6, "squash one"); commit(app, "Alice", a, 6, "squash two")
    git(app, "checkout", "-b", "bobs", "main"); commit(app, "Bob", f"{BOB}@example.test", 5, "bob pr")
    git(app, "push", clone_url(ALICE, MAIN, "app"), "main", "side", "squashed", "bobs")

    secret = os.path.join(tmp, "secret"); os.mkdir(secret)
    git(secret, "init", "-b", "main")
    commit(secret, "Alice", a, 5, "secret one"); commit(secret, "Alice", a, 5, "secret two")
    git(secret, "push", clone_url(ALICE, SECRET, "app"), "main")

    first = pull_request(ALICE, "squashed", "Alice PR")
    comment(BOB, first, "one"); comment(BOB, first, "two"); set_status(BOB, first, "APPROVED")   # same day: 1 review
    comment(ALICE, first, "my own PR")                                                            # not counted
    close(ALICE, first, "merge", {"strategyId": "squash", "message": "squash merge"})
    call(ALICE, "DELETE", f"/rest/branch-utils/latest/projects/{MAIN}/repos/app/branches",
         {"name": "refs/heads/squashed", "dryRun": False})
    second = pull_request(BOB, "bobs", "Bob PR")
    set_status(ALICE, second, "NEEDS_WORK")
    close(BOB, second, "decline")
    # The fork repeats every commit of the source repository.
    call(BOB, "POST", f"/rest/api/latest/projects/{MAIN}/repos/app", {"name": "app"})
    return app


def cleanup(run=RUN):
    alice, bob = f"alice{run.lower()}", f"bob{run.lower()}"
    for project in (f"~{bob}", f"M{run}", f"S{run}"):
        call("admin", "DELETE", f"/rest/api/latest/projects/{project}/repos/app", ok=False)
    for project in (f"M{run}", f"S{run}"):
        call("admin", "DELETE", f"/rest/api/latest/projects/{project}", ok=False)
    for user in (alice, bob):
        call("admin", "DELETE", f"/rest/api/latest/admin/users?name={user}", ok=False)


def main():
    with tempfile.TemporaryDirectory() as tmp:
        with open(os.path.join(tmp, "askpass.sh"), "w") as f:
            f.write('#!/bin/sh\nprintf "%s" "$TEST_PW"\n')
        os.chmod(f.name, 0o700)
        print("Preparing data (app disabled)")
        set_plugin(False)
        try:
            app = seed(tmp)
        finally:
            set_plugin(True)
        wait("backfill", indexed)

        # Alice did the squash merge, so she is the author of that commit.
        # midnight, upper case, feature, merge, side, squash one+two, squash merge = 8; secret 2
        print("Backfill")
        check("alice's own totals", totals(ALICE, ALICE), [10, 1, 1])
        check("bob does not see the private repo", totals(BOB, ALICE), [8, 1, 1])
        check("bob's totals (declined PR counts, 1 review day)", totals(ALICE, BOB), [2, 1, 1])
        days = calendar(ALICE, ALICE)
        check("23:30 UTC is recorded on the next day", (day(20) in days, days.get(day(19))), (False, [1, 0, 0]))
        check("commits of the deleted squash branch", days.get(day(6)), [2, 0, 0])
        check("no commits older than 400 days", day(500) in days, False)

        repos = lambda viewer: {r["project"]: (r["commits"], r["prs"], r["reviews"]) for r in
                                call(viewer, "GET", f"/rest/contributions/1.0/users/{ALICE}/repos")}
        check("repository list (alice)", repos(ALICE), {MAIN: (8, 1, 1), SECRET: (2, 0, 0)})
        check("repository list (bob)", repos(BOB), {MAIN: (8, 1, 1)})
        detail = lambda viewer, ago: call(viewer, "GET", f"/rest/contributions/1.0/users/{ALICE}/day/{day(ago)}")
        check("day details (alice)", sorted(c["message"] for c in detail(ALICE, 5)["commits"]), ["secret one", "secret two"])
        check("day details (bob) leak nothing", detail(BOB, 5)["commits"], [])
        link = detail(ALICE, 7)["commits"][0]["url"]
        check("commit link opens", call(ALICE, "GET", link, ok=False)[0], 200)

        print("Permission and input checks")
        base = f"/rest/contributions/1.0/users/{ALICE}"
        check("no anonymous access", call(None, "GET", base + "/calendar", ok=False)[0], 401)
        check("unknown user", call(ALICE, "GET", "/rest/contributions/1.0/users/nobody/calendar", ok=False)[0], 404)
        check("malformed date", call(ALICE, "GET", base + "/calendar?from=yesterday", ok=False)[0], 400)
        check("admin status is closed to users", call(ALICE, "GET", "/rest/contributions/1.0/admin/status", ok=False)[0] in (401, 403), True)
        check("reindex is closed to users", call(ALICE, "POST", "/rest/contributions/1.0/admin/reindex", {}, ok=False)[0] in (401, 403), True)
        bare = call("admin", "POST", "/rest/contributions/1.0/admin/reindex", ok=False,
                    headers={"X-Atlassian-Token": "", "Origin": "http://evil.example", "Referer": "http://evil.example/"})
        check("XSRF without a body is rejected", bare[0], 403)
        form = call("admin", "POST", "/rest/contributions/1.0/admin/reindex", "x=1", "application/x-www-form-urlencoded",
                    ok=False, headers={"X-Atlassian-Token": "", "Origin": "http://evil.example"})
        check("XSRF with a form is rejected", form[0] in (403, 415), True)
        check("another user's aliases are closed", call(BOB, "GET", base + "/aliases", ok=False)[0], 403)

        print("Alias")
        alias = f"{ALICE}.Home@example.test"
        check("bob's email cannot be claimed", call(ALICE, "POST", base + "/aliases", {"email": f"{BOB}@example.test"}, ok=False)[0], 409)
        check("alias is added", call(ALICE, "POST", base + "/aliases", {"email": alias}), [alias.lower()])
        check("alias picks up the old commit", totals(ALICE, ALICE), [11, 1, 1])
        call(ALICE, "DELETE", base + "/aliases?email=" + urllib.parse.quote(alias))
        check("removing the alias reverts it", totals(ALICE, ALICE), [10, 1, 1])

        print("Idempotency")
        before = (calendar(ALICE, ALICE), calendar(ALICE, BOB))
        call("admin", "POST", "/rest/contributions/1.0/admin/reindex", {})
        time.sleep(1); wait("reindex", indexed)
        check("reindexing does not change the numbers", (calendar(ALICE, ALICE), calendar(ALICE, BOB)), before)

        print("Listeners")
        git(app, "checkout", "side")
        commit(app, "Alice", f"{ALICE}@example.test", 3, "live push")
        git(app, "push", clone_url(ALICE, MAIN, "app"), "side")
        wait("push", lambda: totals(ALICE, ALICE)[0] == 11, 15)
        check("push is counted immediately", totals(ALICE, ALICE), [11, 1, 1])
        third = pull_request(ALICE, "side", "Live PR")
        comment(BOB, third, "live comment")
        wait("PR", lambda: totals(ALICE, BOB)[2] == 2 and totals(ALICE, ALICE)[1] == 2, 15)
        check("PR and comment are counted immediately", (totals(ALICE, ALICE)[1], totals(ALICE, BOB)[2]), (2, 2))
        fourth_branch = "draft"
        git(app, "checkout", "-b", fourth_branch, "main"); commit(app, "Alice", f"{ALICE}@example.test", 2, "draft")
        git(app, "push", clone_url(ALICE, MAIN, "app"), fourth_branch)
        fourth = pull_request(ALICE, fourth_branch, "Review mode")
        comment(BOB, fourth, "pending comment", state="PENDING")
        time.sleep(2)
        check("unpublished comment is not counted", totals(ALICE, BOB)[2], 2)
        call(BOB, "PUT", pr_path(fourth, "/review"), {"participantStatus": "UNAPPROVED", "commentText": ""})
        wait("review", lambda: totals(ALICE, BOB)[2] == 3, 10)
        check("published review comment is counted", totals(ALICE, BOB)[2], 3)
        if "published review comment is counted" in failures:
            print([a["action"] for a in call(BOB, "GET", pr_path(fourth, "/activities"))["values"]])

        print("Reconciliation")
        before = totals(ALICE, ALICE)[0]
        set_plugin(False)
        try:
            git(app, "checkout", "side")
            commit(app, "Alice", f"{ALICE}@example.test", 1, "missed push")
            git(app, "push", clone_url(ALICE, MAIN, "app"), "side")
        finally:
            set_plugin(True)
        wait("reconciliation", lambda: call(ALICE, "GET", f"/rest/contributions/1.0/users/{ALICE}/calendar", ok=False)[0] == 200
             and totals(ALICE, ALICE)[0] > before)
        check("push missed while disabled is picked up", totals(ALICE, ALICE)[0], before + 1)

        print("Settings")
        path = "/rest/contributions/1.0/admin/settings"
        original = call("admin", "GET", path)
        wait("reconciliation to finish", indexed)
        zone = lambda: call(ALICE, "GET", f"/rest/contributions/1.0/users/{ALICE}/calendar")["timezone"]
        reindex = lambda: (call("admin", "POST", "/rest/contributions/1.0/admin/reindex", {}), wait("reindex", indexed))
        try:
            before = totals(ALICE, ALICE)
            call("admin", "PUT", path, {**original, "excluded": [MAIN]})
            commit(app, "Alice", f"{ALICE}@example.test", 1, "excluded push")
            git(app, "push", clone_url(ALICE, MAIN, "app"), "side")
            reindex()
            check("excluded project is not indexed, earlier data stays visible", totals(ALICE, ALICE), before)
            call("admin", "PUT", path, original)
            reindex()
            check("including it again completes the index", totals(ALICE, ALICE), [before[0] + 1, *before[1:]])
            before = totals(ALICE, ALICE), totals(ALICE, BOB)
            call("admin", "PUT", path, {**original, "timezone": "America/New_York"})
            wait("time zone", indexed)
            days = calendar(ALICE, ALICE)
            check("changing the time zone shifts the days", (days.get(day(20)), day(19) in days), ([1, 0, 0], False))
            check("the time zone does not change the totals", (totals(ALICE, ALICE), totals(ALICE, BOB)), before)
        finally:
            wait("reindex", indexed)
            call("admin", "PUT", path, original)
            wait("time zone restored", indexed)
        check("empty setting uses the server's time zone", (original["timezone"], zone(), calendar(ALICE, ALICE).get(day(19))),
              ("", "Europe/Istanbul", [1, 0, 0]))
        check("settings are restored", call("admin", "GET", path), original)

        print("Repository deletion")
        current = totals(ALICE, ALICE)
        call("admin", "DELETE", f"/rest/api/latest/projects/{SECRET}/repos/app")
        check("deleted repo is hidden", totals(ALICE, ALICE), [current[0] - 2, *current[1:]])

    print(f"\n{'FAILED: ' + ', '.join(failures) if failures else 'All tests passed'}  (users: {ALICE}, {BOB})")
    sys.exit(bool(failures))


if __name__ == "__main__":
    try:
        main()
    finally:
        if not os.environ.get("KEEP"):
            cleanup()
