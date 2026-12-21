# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this repo is

One ConfigSource, `F5_BigIP_Configurations`, for a customer's BIG-IP tenants (TMOS 17.5.1.3 on
rSeries, F5OS-A 1.8.3; LTM and APM): it `cat`s chosen files from `/config` over SSH (the user's
Terminal Access must be Advanced Shell) and alerts on every change. It replaces the untested
community `F5_BigIP_Configs` (2020), whose defects are listed in the design.

- Design: `docs/superpowers/specs/2026-12-02-f5-bigip-configsource-design.md`
- Plan: `docs/superpowers/plans/2026-12-02-f5-bigip-configsource.md`
- **The one verification record:** `docs/verification.md`
- Customer-facing docs: `README.md` (the 3 MiB limit is called out on purpose -- user, 2026-12-02)

**Customer work, public repo** (user, 2026-12-21; private until then). Scrub before every push. Customer device names, addresses, portal
names and anything read from their BIG-IPs go only in the gitignored `CLAUDE.local.md` and in
`..\lab-scrub\scrub.py`'s map. Fixtures use stand-ins (`bigip-a.example.com`, `Tenant_A`,
`192.0.2.x`).

## Layout

- `modules/F5_BigIP_Configurations.json` -- compact definition; `build/build.py` expands it to
  the export shape (taken from the community module's portal export) and holds the fixed values
  (config checks, AD settings).
- `scripts/lib/f5_common.groovy` -- prepended whole to both bodies, comments stripped.
  `scripts/F5_BigIP_Configurations.{ad,collect}.groovy` -- the bodies.
- `tests/` -- `F5TestSupport.groovy` (runs a built script as a Collector would; `lib()` exposes
  the preamble's closures), `harness.groovy` (pure functions, then the real remote commands on a
  local shell against `tests/fixtures/config` mounted at `/config`, through the `f5TestExec`
  seam), `live.groovy` + `live.sh` + `live-run.sh` + `sshd/` (real OpenSSH, real JSch, no seam).
- `dist/` is generated, never edited by hand, and **committed** (user, 2026-12-21): rebuild and
  commit it with every change to `modules/`, `scripts/` or `build/`.

## Commands

From the repo root. Rebuild first: every check reads `dist/`.

```sh
python build/build.py
docker compose -f tests/docker-compose.yml run --rm compile
docker compose -f tests/docker-compose.yml run --rm tests      # no per-case filter; read FAILED lines
sh tests/live.sh                                               # about a minute; tears down after
python ../logicmonitor-modules-skill/skill/scripts/lm_lint_module.py --allow-delete-inactive F5_BigIP_Configurations dist
```

Lint must show 0 errors and exactly three WARNs: ConfigSource shared-checks-only, the deliberate
`deleteInactiveInstances` (allowed by the flag), and the generic `autoDeleteInstances is false`
note (its "after 30 days" does not apply: with `deleteInactiveInstances: true` it is immediate).
`autoDeleteInstances` must stay `false`: the import reads it inverted, and Delete Immediately is a
sub-option of the box it ticks; the lint errors on `true` with the flag.

## Rules that bite

- **The wildvalue is the path under `/config` with `/` -> `.`** (`partitions.Tenant_A.bigip.conf`).
  Never change it: it would orphan every instance's history. `f5PathFor` is the only way back to
  a path, and the only thing that lets a name reach the remote shell.
- **A deselected file is deleted at discovery** (`deleteInactiveInstances: true`, user
  2026-12-02). So discovery must exit 2 -- never answer -- whenever its view could be incomplete:
  SSH failure, non-bash shell (no `@@END`), or `/config/bigip.conf` / `bigip_base.conf` not seen.
  Any new failure path in discovery has to keep that property.
- **Collection prints the file exactly** (`print`, not `println`), or every poll reads as a change.
  Every failure exits 2 and prints nothing; printing anything would store it as the config.
- JSch is loaded by name (`Class.forName`), never imported, so the scripts compile and run in the
  harness without it.
- `tests/fixtures/**` is `-text` in `.gitattributes`: fixtures are compared byte for byte
  (`user_alert.conf` has CRLF and no final newline on purpose).
