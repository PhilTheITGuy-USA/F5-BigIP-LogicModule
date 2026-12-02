# Verification record

The one place that says what is proven, and by which layer. Update it when a layer proves (or
disproves) something; nowhere else claims verification.

| What | Local checks | Lab portal import | Live BIG-IP tenant |
|---|---|---|---|
| Export imports as a ConfigSource | lint: 0 errors (3 expected WARNs) | 2026-12-02: refused, "\"-\" is only supported for ConfigSource display name when it is the last char" (`F5 BIG-IP Configurations`); renamed `F5 BigIP Configurations`, lint now errors on it; 2026-12-02: refused again, "Wild value as unique identifier not supported", code 1001; `useWildValueAsUniqueIdentifier` now false, lint errors on true; re-import pending | -- |
| Import keeps every field (export again, diff against `dist/`) | -- | pending | -- |
| `deleteInactiveInstances: true` + `autoDeleteInstances: false` land as Automatically Delete Instances ON, Delete Immediately | lint 2026-12-02 (errors on `true`) | pending (check the AD settings in the UI) | -- |
| Discovery: selection, partitions, guard files, failures | harness 2026-12-02 | -- | pending |
| Collection byte for byte, failures exit 2 | harness 2026-12-02 | -- | pending |
| SSH over real JSch (mwiede 0.2.20, jcraft 0.1.55) to current OpenSSH | live.sh 2026-12-02, both pass | -- | -- |
| SSH handshake with TMOS 17.5.1.3's sshd from the Collector's own JSch | -- | -- | pending |
| A final `print()` without newline reaches the Collector (no flush in the script) | -- | pending (Poll Now) | -- |
| Two unchanged collections are identical (no ignore rules needed) | harness (same bytes twice) | -- | pending |
| Removing a file from `f5.configsource.files` deletes its instance at the next discovery | -- | -- | pending |
| tmsh login shell is reported as such (discovery: no `@@END`; collection: no `@@F5` marker, whatever tmsh's exit code) | harness + live.sh (stand-in tmsh, exit 0 and 1) | -- | pending (real tmsh) |
| Partition copies are never briefly missing during a `tmsh save` (they have no guard) | -- | -- | pending (watch /config/partitions across a save) |
| Customer files under 3 MiB | -- | -- | pending (size of the largest `bigip.conf`) |
