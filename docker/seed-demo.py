#!/usr/bin/env python3
"""Loads one year of sample contributions for the admin user into the local Bitbucket (DEMO project). Run once."""
import base64, json, os, random, subprocess, tempfile, time, urllib.error, urllib.request

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
PW = dict(l.rstrip("\n").split("=", 1) for l in open(os.path.join(ROOT, ".env")) if "=" in l)["ADMIN_PASSWORD"]
REPOS = {"storefront": 700, "web-app": 430, "api": 160, "design-system": 90, "infra": 55, "docs": 25}
random.seed(7)


def post(path, body):
    auth = base64.b64encode(f"admin:{PW}".encode()).decode()
    request = urllib.request.Request("http://localhost:7990/rest/api/latest" + path, json.dumps(body).encode(),
                                     {"Authorization": "Basic " + auth, "Content-Type": "application/json"}, method="POST")
    return json.load(urllib.request.urlopen(request))


def times(count):
    now, result = int(time.time()), []
    while len(result) < count:
        ago = int(random.triangular(0, 365, 40))
        at = now - ago * 86400
        weekday = time.gmtime(at).tm_wday
        if weekday < 5 or random.random() < 0.12:
            burst = min(count - len(result), random.choice([1, 1, 2, 3, 5, 9]))
            result += [at - random.randrange(0, 30000) for _ in range(burst)]
    return sorted(result)


try:
    post("/projects", {"key": "DEMO", "name": "Demo"})
except urllib.error.HTTPError as e:
    raise SystemExit("The DEMO project already exists." if e.code == 409 else f"Error: {e.code}")
with tempfile.TemporaryDirectory() as tmp:
    askpass = os.path.join(tmp, "askpass.sh")
    with open(askpass, "w") as f:
        f.write('#!/bin/sh\nprintf "%s" "$DEMO_PW"\n')
    os.chmod(askpass, 0o700)
    env = {**os.environ, "GIT_ASKPASS": askpass, "DEMO_PW": PW, "GIT_CONFIG_GLOBAL": "/dev/null"}
    for repo, count in REPOS.items():
        post("/projects/DEMO/repos", {"name": repo, "defaultBranch": "main"})
        path = os.path.join(tmp, repo)
        subprocess.run(["git", "init", "-q", "-b", "main", path], check=True, env=env)
        who = lambda at: f"Admin <admin@example.test> {at} +0300"
        stream = []
        for i, at in enumerate(times(count)):
            stream.append(f"commit refs/heads/main\nauthor {who(at)}\ncommitter {who(at)}\n"
                          f"data <<X\n{repo}: improvement {i + 1}\nX\nM 100644 inline n.txt\ndata <<X\n{i}\nX\n")
        for n in range(12):
            stream.append(f"reset refs/heads/feature-{n}\nfrom refs/heads/main\n\ncommit refs/heads/feature-{n}\n"
                          f"author {who(int(time.time()) - n * 90000)}\ncommitter {who(int(time.time()) - n * 90000)}\n"
                          f"data <<X\nFeature {n}\nX\nM 100644 inline f{n}.txt\ndata <<X\n{n}\nX\n")
        subprocess.run(["git", "fast-import", "--quiet"], input="\n".join(stream).encode(), cwd=path, check=True, env=env)
        subprocess.run(["git", "-c", "credential.helper=", "push", "-q", f"http://admin@localhost:7990/scm/DEMO/{repo}.git", "--all"],
                       cwd=path, check=True, env=env, capture_output=True)
        for n in range(random.randrange(3, 12)):
            ref = lambda b: {"id": f"refs/heads/{b}", "repository": {"slug": repo, "project": {"key": "DEMO"}}}
            post(f"/projects/DEMO/repos/{repo}/pull-requests", {"title": f"Feature {n}", "fromRef": ref(f"feature-{n}"), "toRef": ref("main")})
print("Demo data loaded: http://localhost:7990/plugins/servlet/contributions/users/admin")
