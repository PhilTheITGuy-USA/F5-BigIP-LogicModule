# F5 BIG-IP ConfigSource -- design

Date: 2026-12-02. Status: approved by the user, 2026-12-02.

## Intent

A customer runs BIG-IP tenants (TMOS 17.5.1.3) on F5 rSeries appliances (F5OS-A 1.8.3) for LTM
(load balancing) and APM (VPN). They want LogicMonitor to collect the tenants' tmsh configuration
files, keep their history, and **alert on every change**. The customer decides how to act on
those alerts (alert rules, escalation); the module does not try to judge which changes matter.

## Starting point

The LM Exchange community module `F5_BigIP_Configs` (namespace `lmandreykitsen`, 2020; a copy was
reviewed from the user's Downloads, untested). It SSHes in as `ssh.user`/`ssh.pass` and runs
`cat /config/<file>` for up to 12 files, one instance per file. The approach is sound and needs
Advanced Shell (bash) as the user's terminal access, which the customer has set. It is fixed
rather than rewritten.

Defects it has, all fixed here:

1. The SSH helper swallows every exception and returns `null`; collection then prints `null`
   and exits 0, so a failed login is stored as a config ("null"), raising a false change alert
   while the retrieval check stays quiet. A missing file stores an empty config the same way.
2. `deleteInactiveInstances: true` deletes instances and their config history as soon as one
   discovery run leaves them out.
3. Only `/config/*` is read; partition configs (`/config/partitions/<name>/bigip.conf`) are missed.
4. No Groovy 4 pin; `finally` can throw on a session
   that never opened.

## Approaches

- **A. Fix the community module: SSH + `cat` (chosen by the user).** Collects the files
  themselves over the Advanced Shell access already in place.
- B. iControl REST `/mgmt/tm/util/bash` running `cat`: no SSH, but needs an Administrator-role
  REST account and a second credential, for no gain here.
- C. `tmsh -q show running-config`: would catch unsaved changes, but is not the files (different
  order and format, larger). Left as a possible later addition.

## Design

**One ConfigSource, `F5_BigIP_Configurations`** (renamed by the user, 2026-12-02, so it never
collides with or overwrites the community `F5_BigIP_Configs` in a portal; a new module, and the
community one's `registryMetadata`/`integrationMetadata` are not carried over). Script collection,
multi-instance, one instance per file, `fileFormat: arbitrary`, collection every 4h (as the
community module; 1h is available).

**AppliesTo:** `hasCategory("F5") && ssh.user && ssh.pass`, as the community module. Credentials
stay LM's standard `ssh.user`/`ssh.pass`; `ssh.port` optional (default 22).

**Choosing the files.** A resource (or group) property, `f5.configsource.files`: a
comma-separated list of names from the 12 below, or `all`. Unset means
`bigip_base.conf,bigip.conf`. Discovery offers only selected files that exist on the device;
an unknown name in the list stops discovery (exit non-zero, nothing added or deleted) -- a
misspelt name must not read as deselecting a file and delete its history (final review,
2026-12-02; it was "ignored and reported" before deletion on deselect was chosen).

| File | What it holds |
|---|---|
| `bigip_base.conf` | VLANs, self IPs, DSC, provisioning (**default**) |
| `bigip.conf` | virtual servers, pools, profiles, iRules, APM access policies (**default**) |
| `bigip_script.conf` | iApps templates |
| `bigip_user.conf` | user accounts -- **includes password hashes** |
| `user_alert.conf` | custom alerts |
| `profile_base.conf`, `low_profile_base.conf`, `cipher.conf`, `daemon.conf` | F5 defaults |
| `BigDB.dat` | database keys |
| `bigip.license` | licence -- **includes the registration key** |
| `startup` | custom startup script |

`technicalNotes` warns that anyone who can view the config in the portal sees the sensitive
files' contents, and that `bigip.conf`/`bigip_base.conf` carry F5-encrypted secrets
(`$M$...` passphrases).

**Partitions.** When `bigip.conf` is selected, discovery also lists every
`/config/partitions/<name>/bigip.conf` (and `bigip_base.conf` when that is selected). A tenant
using only `/Common` gets nothing extra.

**Instance identity.** Wildvalue = the path under `/config` with `/` replaced by `.`:
`bigip.conf`, `partitions.<name>.bigip.conf`. Unambiguous (no top-level file starts with
`partitions.`), stable, and reversible to the path. `useWildValueAsUniqueIdentifier: false`: a ConfigSource
refuses true on import ("Wild value as unique identifier not supported", code 1001, portal
2026-12-02).
Collection rebuilds the path from the wildvalue and refuses (exit non-zero) any wildvalue that is
not an allowed name or `partitions.<[A-Za-z0-9._-]+>.<allowed name>`, so the wildvalue can never
inject a shell command.

**Failure handling.**
- Discovery: any SSH or command failure -> stderr, exit non-zero, so existing instances stay.
  Only a successful discovery changes the instance list.
- **A file removed from `f5.configsource.files` stops being collected** (user, 2026-12-02): discovery
  stops listing it and `deleteInactiveInstances: true` deletes its instance, with its config
  history, at that discovery (hourly, or at once with Run Active Discovery). Re-adding the file
  starts a new instance. Guard: every BIG-IP has `/config/bigip.conf` and
  `/config/bigip_base.conf`, so a discovery that cannot see either exits non-zero instead of
  answering -- the two main files are never deleted by a glitch. The skill's lint errors on
  `deleteInactiveInstances: true`; it gains a narrow, named opt-out (`--allow-delete-inactive
  <module>`) with a mutation test, used for this module only.
- Collection: SSH failure, non-zero exit from `cat`, or empty output -> stderr, exit non-zero, so
  the retrieval check alerts and no config is stored. Output is printed only on success.

**Config checks.**
- `RetrievalTest` (`fetch`, warn): the config could not be collected.
- `DifferenceTest` (`ignore`, warn): **any** change alerts. `clearAfterAck: true`, as the
  community module. Ignore rules start empty; volatile lines found in the first real collections
  (if any) are added then.

## Constraints and unknowns (verify, don't assume)

- **SSH handshake** with TMOS 17.5 from the Collector's bundled JSch -- unverified; the first
  Poll Now / Test Script proves it.
- **Category `F5`** on the customer's tenants -- check which category their F5 resources carry.
  An rSeries F5OS-A host that also carries it would fail retrieval (no `/config` tmsh files).
- **Volatile lines** in the files -- unknown until a real file pair is collected twice.
- **3 MiB per config** -- a very large `bigip.conf` (many APM policies or iRules) could exceed it.
  A file over the limit fails collection with a message naming its size. The customer README
  calls the limit out explicitly (user, 2026-12-02).
- The JSON shape is copied from the community module, which is a portal export; the import of
  the rebuilt module is still to be proven in the lab portal.

## Non-goals

Monitoring the F5OS-A platform layer; unsaved running config (approach C); changing anything on
the device (read-only `ls`/`cat`).

## Left to the builder

The repo machinery (compact definition -> `build/build.py` -> `dist/`, Docker tests with a mock
SSH server, lint) follows the workspace suites; the tests must show a failed login and a missing
file exit non-zero and print nothing, and that `f5.configsource.files` selects exactly what it
names.
