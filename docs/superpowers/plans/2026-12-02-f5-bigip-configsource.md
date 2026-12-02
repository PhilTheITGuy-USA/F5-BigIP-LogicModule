# F5 BIG-IP ConfigSource Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build `F5_BigIP_Configurations`, a ConfigSource that collects chosen tmsh config files from BIG-IP tenants over SSH (Advanced Shell) and alerts on every change.

**Architecture:** One compact module definition plus two Groovy bodies (discovery, collection) and a shared preamble; `build/build.py` assembles them into an importable ConfigSource JSON in `dist/`. Tests run the assembled scripts in Groovy 4 / JDK 17 (Docker): a harness against a fake `/config` tree through a shell seam, and a live test against a real OpenSSH server through real JSch.

**Tech Stack:** Groovy 4 (Collector runtime), JSch loaded by name, Python 3 stdlib build, Docker (`groovy:4-jdk17`, `alpine:3.20` sshd), the workspace skill's `lm_lint_module.py`.

**Spec:** `docs/superpowers/specs/2026-12-02-f5-bigip-configsource-design.md`

**Pattern to copy:** `..\MySQL-Tungsten-LogicModule` -- its SSH helper (`scripts/lib/tungsten_common.groovy`: `tungstenProp`, `tungstenQuote`, `tungstenKeyFile`, `tungstenExec`), test support (`tests/TungstenTestSupport.groovy`), live test (`tests/live.sh`, `tests/live-run.sh`, `tests/sshd/Dockerfile`) and `tests/docker-compose.yml`. Copy and rename `tungsten` -> `f5`; do not import from that repo.

## Global Constraints

- Module `name` `F5_BigIP_Configurations`; `displayedAs` `F5 BIG-IP Configurations`; `group` `F5`.
- ConfigSource shape: `type` 6, `dataSourceType` 2, `collectionMethod` `script`, `multiInstance` true, `fileFormat` `arbitrary`, `collectionInterval` `4h`, `useWildValueAsUniqueIdentifier` true, `registryMetadata` `{}`; no `version`, no `integrationMetadata`, no `originId`.
- AppliesTo `hasCategory("F5") && ssh.user && ssh.pass`. Credentials `ssh.user`, `ssh.pass`; `ssh.port` optional, default 22.
- `activeDiscovery`: `deleteInactiveInstances` **true** (user, 2026-12-02: a deselected file's instance is deleted at the next successful discovery), `autoDeleteInstances` true, `discoveryInterval` `60m` (planner's call; allowed set `0m`/`15m`/`60m`/`1440m`).
- `configChecks`: exactly `RetrievalTest` (`fetch`, `warn`) and `DifferenceTest` (`ignore`, `warn`, `clearAfterAck` true, every ignore list empty, `ignoreBlank`/`ignoreSpaces` false) -- every change alerts.
- File selection property `f5.configsource.files`: comma-separated names from the 12, or `all`; unset/blank = `bigip_base.conf,bigip.conf`.
- The 12 names, in this order: `bigip_base.conf`, `bigip.conf`, `bigip_script.conf`, `bigip_user.conf`, `user_alert.conf`, `profile_base.conf`, `low_profile_base.conf`, `cipher.conf`, `daemon.conf`, `BigDB.dat`, `bigip.license`, `startup`.
- Partition files: `partitions/<name>/bigip.conf` and `partitions/<name>/bigip_base.conf`, each only when its top-level name is selected; partition names `[A-Za-z0-9._-]+`.
- Wildvalue = path under `/config` with `/` -> `.`. Never change this scheme after release.
- Every failure: reason on stderr, exit 2, print nothing. Success: exit 0.
- Max config 3 MiB (3145728 bytes).
- Tracked files use stand-ins only (`192.0.2.x`, `Tenant_A`, `<portalname>`); customer details go in gitignored `CLAUDE.local.md`. Private repo.

## Review Focus

1. **User's shell is tmsh, not bash** -> discovery and collection exit 2 with a message naming "Advanced Shell"; no instance lost, nothing stored. (Task 3, Task 4 tests.)
2. **Messy `f5.configsource.files`** (`" bigip.conf , ,ALL"`, duplicates, wrong case of a name) -> trimmed, `all` matched case-insensitively, duplicates dropped, file names matched exactly; unknown names reported on stderr, not fatal unless nothing valid is left. (Task 2 tests.)
3. **A file deselected after discovery** -> the next successful discovery no longer lists it, so its instance is deleted and never collected again; a discovery that cannot see `bigip.conf` or `bigip_base.conf` at the top level exits 2 instead, so a glitch never empties the list. (Task 3 tests.)
4. **Config over 3 MiB** -> exit 2 naming the size and the limit, nothing printed. (Task 4 test.)
5. **Unchanged file reads identical twice** -> output is the file's bytes exactly: no added newline, UTF-8 preserved, CRLF untouched, so no false change. (Task 4 test.)

---

### Task 0: Lint opt-out for deliberate immediate deletion (skill repo)

**Files (in `..\logicmonitor-modules-skill`):**
- Modify: `skill/scripts/lm_lint_module.py` (the `deleteInactiveInstances` check)
- Modify: `tests/test_tools.py` (a mutation case)
- Modify: `skill/SKILL.md` or `skill/references/module-export-schema.md` (one line on the opt-out)

**Interfaces:**
- Produces: `lm_lint_module.py --allow-delete-inactive <moduleName>` (repeatable). For a module whose `name` matches, `deleteInactiveInstances: true` is reported as `WARN ... allowed by --allow-delete-inactive` instead of `ERROR`; every other module still errors.

- [ ] **Step 1: Write the failing test** in `tests/test_tools.py`: the Proxmox fixture DataSource mutated to `deleteInactiveInstances: true` still exits 1; linted with `--allow-delete-inactive <its name>` exits 0 and prints the WARN; with a different name exits 1.
- [ ] **Step 2: Run** `python tests/test_tools.py` -- Expected: the new case FAILS.
- [ ] **Step 3: Implement** the flag.
- [ ] **Step 4: Run** `python tests/test_tools.py` -- Expected: `ALL PASSED`. Then `python ../lab-scrub/check.py` -- exit 0.
- [ ] **Step 5: Commit** in the skill repo (`lint: --allow-delete-inactive for a deliberate per-module opt-out`). Not pushed.

### Task 1: Repo, build and an importable module

**Files:**
- Create: `modules/F5_BigIP_Configurations.json` (compact definition)
- Create: `scripts/lib/f5_common.groovy` (header + `//!/lib-groovy/v4` only for now)
- Create: `scripts/F5_BigIP_Configurations.ad.groovy`, `scripts/F5_BigIP_Configurations.collect.groovy` (stubs: `return 2`)
- Create: `build/build.py`
- Modify: `.gitignore` (add `dist/`, OS files, as Tungsten's)

**Interfaces:**
- Produces: `python build/build.py` -> `dist/F5_BigIP_Configurations.json` (full export) and `dist/scripts/F5_BigIP_Configurations.{ad,collect}.groovy` (preamble + body, `//!/lib-groovy/v4` first line). Exit 1 with a message per problem.
- Compact definition keys: `name`, `displayedAs`, `group`, `description`, `appliesTo`, `searchKeywords`, `technicalNotes`, `collectionInterval`, `discoveryInterval`, `adScript`, `collectScript`.

- [ ] **Step 1: Write the compact definition.** `technicalNotes` must cover: Advanced Shell required; `f5.configsource.files` and its default; partition files; `bigip_user.conf` holds password hashes and `bigip.license` the registration key, visible to anyone who can view configs; `bigip.conf`/`bigip_base.conf` carry F5-encrypted `$M$` secrets; every change alerts (`DifferenceTest`); a file removed from the property has its instance and history deleted at the next discovery; the 3 MiB per-file limit and what happens over it; read-only (`ls`/`cat` only).
- [ ] **Step 2: Write `build/build.py`.** Assemble each script as preamble (comments stripped, `//!/lib-groovy/v4` kept first) + body; emit the export with every Global Constraints value; fail when: a key in the definition is unknown, `discoveryInterval` is outside the allowed set, an assembled script exceeds 49135 characters, any text field other than the scripts exceeds 4096 characters.
- [ ] **Step 3: Build and lint.**
  Run: `python build/build.py && python ../logicmonitor-modules-skill/skill/scripts/lm_lint_module.py --allow-delete-inactive F5_BigIP_Configurations dist`
  Expected: build exits 0; lint has no `ERROR`, and only the configsource "shared checks only" `WARN`.
- [ ] **Step 4: Commit** (`feat: build an importable F5_BigIP_Configurations ConfigSource`).

### Task 2: Pure functions: selection and instance identity

**Files:**
- Modify: `scripts/lib/f5_common.groovy`
- Create: `tests/F5TestSupport.groovy` (copy of `TungstenTestSupport`, renamed; seam binding `f5TestExec`; plus `Map lib()` that evaluates `scripts/lib/f5_common.groovy` in a `Props`-backed binding and returns the binding, so closures are callable as `lib.f5Selected(...)`)
- Create: `tests/harness.groovy`, `tests/docker-compose.yml` (`compile` and `tests` services as Tungsten's; `tests` also mounts `./fixtures/config:/config:ro`; env `F5_MODULE_ROOT=/work`)

**Interfaces:**
- Produces, in `f5_common.groovy`:
  - `F5_CONFIG_DIR = '/config'`, `F5_MAX_CONFIG_BYTES = 3145728`
  - `F5_FILES`: `LinkedHashMap<String,String>` name -> description (12, Global Constraints order; descriptions from the spec's table)
  - `F5_PARTITIONED = ['bigip_base.conf', 'bigip.conf']`
  - `f5Prop(String key) -> String|null` (trimmed; null when blank)
  - `f5Selected(String value) -> [files: List<String>, unknown: List<String>]` (files in `F5_FILES` order)
  - `f5WildvalueFor(String relPath) -> String`
  - `f5PathFor(String wildvalue) -> String|null` (relative path; null unless a top-level name or `partitions.<[A-Za-z0-9._-]+>.<partitioned name>`)

- [ ] **Step 1: Write failing harness cases.**
```groovy
assert lib.f5Selected(null).files == ['bigip_base.conf', 'bigip.conf']
assert lib.f5Selected('  ').files == ['bigip_base.conf', 'bigip.conf']
assert lib.f5Selected(' bigip.conf , ,BigDB.dat,bigip.conf').files == ['bigip.conf', 'BigDB.dat']
assert lib.f5Selected('ALL').files == lib.F5_FILES.keySet().toList()  // 12
assert lib.f5Selected('bigip.conf,BIGIP.CONF,nope').unknown == ['BIGIP.CONF', 'nope']
assert lib.f5WildvalueFor('partitions/Tenant_A/bigip.conf') == 'partitions.Tenant_A.bigip.conf'
assert lib.f5PathFor('partitions.Tenant.A.bigip_base.conf') == 'partitions/Tenant.A/bigip_base.conf'
assert lib.f5PathFor('bigip.license') == 'bigip.license'
[null, '', 'passwd', 'partitions..bigip.conf', 'partitions.x.bigip.license',
 "bigip.conf;reboot", 'partitions.a b.bigip.conf', '..bigip.conf'].each { assert lib.f5PathFor(it) == null }
```
  (Write each as a `note(...)` PASS/FAILED line, as Tungsten's harness does.)
- [ ] **Step 2: Run** `python build/build.py && docker compose -f tests/docker-compose.yml run --rm tests` -- Expected: FAILED lines for every case.
- [ ] **Step 3: Implement** the constants and closures above.
- [ ] **Step 4: Run** the tests -- Expected: `ALL PASSED`; then `run --rm compile` -- every script `PASS`.
- [ ] **Step 5: Commit** (`feat: file selection and wildvalue scheme`).

### Task 3: Active Discovery

**Files:**
- Modify: `scripts/lib/f5_common.groovy`, `scripts/F5_BigIP_Configurations.ad.groovy`, `tests/harness.groovy`
- Create: `tests/fixtures/config/` -- synthetic tmsh-syntax `bigip_base.conf`, `bigip.conf` (an `ltm virtual`, `ltm pool`, an `apm profile access` stanza; stand-in addresses `192.0.2.x`), `bigip_user.conf`, `BigDB.dat`, `partitions/Tenant_A/bigip.conf`, `partitions/Tenant_B/bigip_base.conf`, `partitions/bad name/bigip.conf`; no `startup`.

**Interfaces:**
- Consumes: Task 2's closures.
- Produces: `f5Quote(String) -> String`, `f5KeyFile()`, `f5Exec(String command) -> [exit:int, bytes:byte[], err:String]` (Tungsten's, renamed; seam `f5TestExec`); `f5DiscoveryCommand(List<String> files) -> String`; `f5ParseDiscovery(String output) -> List<String>` (relative paths, sorted; throws `IllegalStateException` when the `@@END` marker is missing).
- Discovery output, one line per file: `<wildvalue>##<relPath>##<description>`; a partition file's description is `<F5_FILES description> (partition <name>)`.

Remote command shape (POSIX sh; the remote is bash):
```sh
cd /config || exit 3
for n in '<sel1>' '<sel2>'; do [ -f "$n" ] && echo "@@FILE $n"; done
for n in '<partitioned sel>'; do for f in partitions/*/"$n"; do [ -f "$f" ] && echo "@@FILE $f"; done; done
echo "@@END"
```

- [ ] **Step 1: Write failing harness cases** (seam runs the command with `sh -c` in the container, where `/config` is the fixture tree):
  - default selection -> lines for exactly `bigip_base.conf`, `bigip.conf`, `partitions/Tenant_A/bigip.conf`, `partitions/Tenant_B/bigip_base.conf`, exit 0;
  - `f5.configsource.files=all` -> adds `bigip_user.conf`, `BigDB.dat`; no `startup` line;
  - `bigip_user.conf` only -> that one line, no partition lines;
  - `partitions/bad name/bigip.conf` -> no line, its path on stderr;
  - unknown name in the property -> named on stderr, exit 0;
  - only unknown names -> exit 2, nothing printed;
  - seam answers with `@@END` but without `bigip.conf` or without `bigip_base.conf` at the top level -> exit 2 naming the missing file, nothing printed;
  - seam returns exit 3 (no `/config`) -> exit 2, stderr says not a BIG-IP tenant;
  - seam returns tmsh's `Syntax Error: "cd" unknown property` with exit 0 and no `@@END` -> exit 2, stderr contains `Advanced Shell`, nothing printed;
  - seam throws (auth failure) -> exit 2, nothing printed.
- [ ] **Step 2: Run** the tests -- Expected: the new cases FAIL.
- [ ] **Step 3: Implement** the closures and the AD body.
- [ ] **Step 4: Run** tests and compile -- Expected: `ALL PASSED`, every compile `PASS`.
- [ ] **Step 5: Commit** (`feat: discover selected config files and partitions`).

### Task 4: Collection

**Files:**
- Modify: `scripts/lib/f5_common.groovy`, `scripts/F5_BigIP_Configurations.collect.groovy`, `tests/harness.groovy`
- Create: `tests/fixtures/config/user_alert.conf` (contains a UTF-8 `é`, CRLF line endings, no trailing newline)

**Interfaces:**
- Consumes: `f5PathFor`, `f5Quote`, `f5Exec`, `F5_MAX_CONFIG_BYTES`.
- Produces: `f5CollectCommand(String relPath) -> String` = `cat -- '/config/<relPath>'` (quoted with `f5Quote`). The script reads `##WILDVALUE##`, writes the file's bytes to stdout unchanged (`System.out.write(bytes); System.out.flush()` -- not `println`).

- [ ] **Step 1: Write failing harness cases:**
  - `bigip.conf` -> stdout bytes equal the fixture file's bytes, exit 0;
  - `user_alert.conf` (unselected by default) -> collected byte-for-byte (`é`, CRLF, no trailing newline kept), exit 0;
  - `partitions.Tenant_A.bigip.conf` -> that file;
  - wildvalue `bigip.conf;reboot` -> exit 2, seam never called;
  - `startup` (absent) -> `cat` exits 1 -> exit 2, stderr names the file, nothing printed;
  - seam returns exit 0 and zero bytes -> exit 2 ("empty"), nothing printed;
  - seam returns 3145729 bytes -> exit 2 naming size and 3 MiB limit, nothing printed;
  - seam returns tmsh's syntax error text with non-zero exit -> exit 2, stderr contains `Advanced Shell`;
  - seam throws -> exit 2, nothing printed.
- [ ] **Step 2: Run** -- Expected: new cases FAIL.
- [ ] **Step 3: Implement** the collect body and `f5CollectCommand`.
- [ ] **Step 4: Run** tests and compile -- Expected: `ALL PASSED`; then build + lint as Task 1 Step 3.
- [ ] **Step 5: Commit** (`feat: collect config files byte-for-byte`).

### Task 5: Live test over real SSH

**Files:**
- Create: `tests/sshd/Dockerfile` (alpine:3.20, openssh, bash; user `admin` with password `adminpw` and login shell `/bin/bash`; user `tmshuser` / `tmshpw` whose login shell is a script that prints `Syntax Error: "<first word>" unknown property` and exits 1; copies `fixtures/config` to `/config`)
- Create: `tests/live.groovy`, `tests/live.sh`, `tests/live-run.sh` (Tungsten's, renamed; env `F5_MODULE_ROOT`; runs once per JSch: `com.github.mwiede:jsch:0.2.20`, `com.jcraft:jsch:0.1.55`)
- Modify: `tests/docker-compose.yml` (`bigip` and `live` services under profile `live`, network `f5-live`)

- [ ] **Step 1: Write `live.groovy` cases** (no seam): `admin` password -> discovery lists the default set; collect `bigip.conf` equals the fixture bytes; wrong password -> exit 2 both scripts; `tmshuser` -> exit 2 with `Advanced Shell`; `ssh.port` 2222 (closed) -> exit 2 within the connect timeout.
- [ ] **Step 2: Run** `sh tests/live.sh` -- Expected: `LIVE: ALL PASSED` for mwiede. Legacy 0.1.55 may fail the handshake against current OpenSSH; record its result, don't fail the build on it (TMOS 17.5's sshd is older and is what counts).
- [ ] **Step 3: Commit** (`test: live SSH test with both JSch builds`).

### Task 6: Docs and handover

**Files:**
- Create: `CLAUDE.md` (what the repo is, private/customer rule, commands, rules that bite: wildvalue scheme frozen, JSch by name, stdout bytes unchanged, fail = exit 2 + nothing printed), `README.md` (what it collects, a **3 MiB per-file limit** section of its own -- a file over it is not collected and raises the retrieval alert --, setup: Advanced Shell user, `ssh.user`/`ssh.pass`, `F5` category, `f5.configsource.files` examples, sensitive files, removing a file deletes its instance and history at the next discovery), `docs/verification.md` (the one verification record: local checks done; portal import and live tenant pending)
- Modify: `..\CLAUDE.md` (workspace folder list: `F5-BigIP-LogicModule\` private, customer work; scrub-rule exception list)

- [ ] **Step 1: Write the three files and the workspace entries.**
- [ ] **Step 2: Full check from the repo root:** `python build/build.py`, `compile`, `tests`, `sh tests/live.sh`, lint -- Expected: as in Tasks 1-5. Then `python ../lab-scrub/check.py` -- Expected: exit 0.
- [ ] **Step 3: Commit** (`docs: README, CLAUDE.md and verification record`).

**After this plan (not tasks here):** import into the lab portal, export it back and diff against `dist/`; Poll Now on a lab or customer-sandbox tenant; add ignore rules if two unchanged collections differ; record each in `docs/verification.md`; feed ConfigSource import findings back into the skill (`references/other-module-types.md`, lint, mutation case).
