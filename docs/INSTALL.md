# Installation (for Bitbucket administrators)

Required: Bitbucket Data Center 10.2.x and system administrator permission. Try it on a test server first.

## 1. App signing

UPM 8, which ships with Bitbucket 10.2, rejects an unsigned app with "Signature check failed!". The choice between the options below is the administrator's.

### Using the published release

Each [release](https://github.com/hkaplay/bitbucket-contributions-heatmap/releases) contains three files: the jar, its signature
(`.jar.sig.txt`) and the certificate `hkaplay-app-signing.pem`. Put the certificate in the truststore as described for the
server administrator in option A, then paste the contents of the signature file when uploading the jar.
Trusting this certificate means trusting every app signed with it; if you prefer not to, build and sign the app yourself with option A.

### Option A: Sign with an in-house certificate (recommended for your own builds)

**The person who builds the app** generates a key and certificate once (OpenSSL 3; the `openssl` bundled with macOS is not sufficient):

```bash
cat > app-signing.cfg <<'EOF'
[req]
distinguished_name = dn
x509_extensions = v3
prompt = no
[dn]
CN = In-house Bitbucket Apps
[v3]
subjectKeyIdentifier = hash
authorityKeyIdentifier = keyid:always,issuer
basicConstraints = critical, CA:true
keyUsage = critical, digitalSignature
extendedKeyUsage = critical, codeSigning
EOF
```

```bash
openssl genpkey -algorithm ed25519 -out app-signing.key
```

```bash
openssl req -new -x509 -days 700 -key app-signing.key -config app-signing.cfg -extensions v3 -out app-signing.pem
```

`app-signing.key` is secret: do not copy it to the server or commit it to a repository. Anyone who obtains this key can sign
an app that the server will accept. Before the certificate expires, generate a new one and add it to the truststore.

The jar is signed for every release:

```bash
openssl pkeyutl -sign -inkey app-signing.key -rawin -in bitbucket-contributions-1.0.0.jar -out plugin.sig
```

```bash
openssl base64 -A -in plugin.sig
```

The output of the last command is the signature to paste into the upload dialog.

**The server administrator** puts the certificate in the truststore. The default location is `<Bitbucket shared home>/upmconfig/truststore`;
use `-Datlassian.upm.configuration.directory=...` for a different location.

```bash
sudo install -d -o root -g root -m 755 /var/atlassian/application-data/bitbucket/shared/upmconfig/truststore
```

```bash
sudo install -o root -g root -m 644 app-signing.pem /var/atlassian/application-data/bitbucket/shared/upmconfig/truststore/
```

- For security, UPM requires that the user running Bitbucket **neither owns nor can write to** this folder and its files.
  Otherwise the check fails even if the signature is correct.
- If you also install Marketplace apps, add Atlassian's certificates to the same folder; the official documentation below lists where to get them.

### Option B: Disable the signature check

Add this to `bitbucket.properties` or `upmconfig/upm.properties` and restart Bitbucket:

```properties
atlassian.upm.signature.check.disabled=true
```

> **Warning:** This disables the check for **all apps**, not just this one. Someone who takes over an administrator account
> could upload an app that runs any code on the server. If you choose this option, remove the line after installation and restart.

Source: Atlassian, "Configuring UPM app signature check" and "Generating app signature and verification certificate using OpenSSL".

## 2. Upload

1. **Administration → Manage apps → Upload app**
2. Select `bitbucket-contributions-1.0.0.jar`; unless the check is disabled, also paste the signature.
3. "Contributions Heatmap for Bitbucket" should appear in the list as *Enabled*.

If there is no *Upload app* button, add `-Dupm.plugin.upload.enabled=true` to the JVM options and restart.

## 3. Initial indexing

It starts automatically right after installation: the last 400 days of commits, PRs and reviews in all repositories are scanned.
By default, 2 repositories are processed at a time with a short pause between pages. The duration on a large server has **not been measured**;
we recommend doing the first installation outside working hours.

If there are projects you want to exclude (mirrors, archives), open the settings as soon as you have uploaded the app.

## 4. Settings and monitoring

**Administration → Contributions** (system administrators only):

| Setting | Default | Note |
|---|---|---|
| Time zone | empty: the server's time zone | E.g. `Europe/Istanbul`. Changing it deletes and recalculates review days and restarts indexing |
| Excluded | empty | One `PROJECT` or `PROJECT/repo` per line. Contributions already indexed stay visible |
| Repositories processed at once | 2 | 1–8 |
| Batch size | 500 | 50–1000 |

The server's time zone is that of the JVM running Bitbucket (`TZ` or `-Duser.timezone`; often UTC in containers).
The placeholder in the empty field shows this value. If the server's time zone changes later, the app notices at startup
and recalculates review days.

The same page shows progress, and the last indexing time and error for each repository. A repository that failed is rescanned from scratch in the next run.
The same information is available from `GET /rest/contributions/1.0/admin/status`. In `atlassian-bitbucket.log`, the line
`Contribution indexing finished` marks the end of a run.

Every night at 03:00 (in the configured time zone), and whenever the app starts, missed pushes and PRs are picked up.

## 5. What to tell users

Users who commit with an email other than the one on their account add it under **Manage account → Contributions**;
their old commits are counted immediately. An administrator can do the same for anyone from the settings page. Ownership of the address is not verified;
an address that belongs to another account, or that someone else has added, is not accepted.

## Upgrading and uninstalling

Upload a new version the same way; the index is kept. After uninstalling, the tables (`AO_…_CONTRIB…`) remain in the database.
