# F5 BIG-IP Configurations -- LogicMonitor ConfigSource

`F5_BigIP_Configurations` collects F5 BIG-IP configuration files over SSH, keeps their history
in LogicMonitor, and raises an alert on every change. Built for BIG-IP tenants (TMOS 17.5.x)
running on F5 rSeries appliances (F5OS-A 1.8.x), covering LTM and APM; it reads only files in
`/config`, so it applies to any BIG-IP that has them.

## What it collects

By default, two files, which hold the configuration you manage day to day:

| File | What it holds |
|---|---|
| `/config/bigip_base.conf` | Base network and system configuration: VLANs, self IPs, device service clustering, provisioning |
| `/config/bigip.conf` | Traffic management configuration: virtual servers, pools, profiles, iRules, APM access policies, authentication |

Objects in partitions other than `/Common` live in each partition's own copy,
`/config/partitions/<partition>/bigip.conf` (and `bigip_base.conf`). Those are collected too,
each as its own instance, whenever the top-level file is selected.

Ten more files can be selected (see [Choosing the files](#choosing-the-files)): `bigip_script.conf`,
`bigip_user.conf`, `user_alert.conf`, `profile_base.conf`, `low_profile_base.conf`, `cipher.conf`,
`daemon.conf`, `BigDB.dat`, `bigip.license`, `startup`.

## Size limit: 3 MiB per file

**LogicMonitor stores at most 3 MiB (3,145,728 bytes) per configuration file.** A file larger than
that is **not collected at all** -- not truncated -- and its instance raises the `RetrievalTest`
alert, whose message gives the file's size. Earlier versions of that file stay in the history.

`bigip.conf` is the file most likely to grow past the limit, on a device with many APM access
policies or large iRules. To check a file's size on the BIG-IP, from Advanced Shell:

```sh
ls -l /config/bigip.conf /config/bigip_base.conf /config/partitions/*/bigip*.conf
```

## Requirements

- A BIG-IP user for LogicMonitor whose **Terminal Access is Advanced Shell** (bash). Under `tmsh`
  the commands cannot run; collection fails and the alert says so.
- That user's credentials on the device (or a group above it) in LogicMonitor:
  - `ssh.user`, `ssh.pass` (required)
  - `ssh.port` (optional, default 22)
- The device in LogicMonitor carries the `F5` system category (check its `system.categories`
  property). The module applies to `hasCategory("F5") && ssh.user && ssh.pass`. Do not give the
  rSeries F5OS-A platform itself these credentials and category: it has no `/config` files.

The module only reads: it lists files in `/config` and reads them with `cat`. It changes nothing on
the BIG-IP.

## Choosing the files

Set the property **`f5.configsource.files`** on a device or a device group:

| Value | Collects |
|---|---|
| *(not set)* | `bigip_base.conf`, `bigip.conf` and their partition copies |
| `bigip.conf` | `bigip.conf` and its partition copies only |
| `bigip_base.conf,bigip.conf,bigip_script.conf` | those three (and the partition copies of the first two) |
| `all` | all 12 files that exist on the device |

Names are comma-separated and must be spelled exactly as above (case matters). **If any name is
not one of the 12, discovery stops and changes nothing** -- otherwise a misspelt name would count
as removing that file and delete its history. Until the list is fixed, new files and partitions
are not picked up; the reason shows in the module's *Test Active Discovery* output.

**Removing a file from the list stops its collection:** at the next Active Discovery (hourly, or
straight away with *Run Active Discovery* on the device) the file's instance is deleted, **together
with its stored configuration history**. Adding the file back starts a new instance with a new
history.

Discovery never deletes anything when it fails: if the device cannot be reached, the login fails,
the user is not on Advanced Shell, or `/config/bigip.conf` or `/config/bigip_base.conf` cannot be
seen, discovery reports an error and leaves every instance as it was.

## Sensitive content

Anyone who can view configurations in LogicMonitor can read the collected files. Before selecting
them, note that:

- `bigip_user.conf` holds BIG-IP user accounts **including password hashes**;
- `bigip.license` holds the **registration key**;
- `bigip.conf` and `bigip_base.conf` carry F5-encrypted secrets (`$M$...` values such as SSL key
  passphrases and APM AAA server passwords).

## Alerts

| Check | Raises a warning when |
|---|---|
| `DifferenceTest` | the file changed since the previous collection -- **every change alerts** |
| `RetrievalTest` | the file could not be collected: SSH or login failure, user not on Advanced Shell, file missing or empty, or over 3 MiB |

How the change alerts are routed, escalated or acknowledged is up to your alert rules.
Collection runs every 4 hours; changes made and reverted between two collections are not seen,
and a change becomes visible only once it is saved to the configuration files (a change made in
`tmsh` needs `tmsh save sys config`).

## Installing

Import `dist/F5_BigIP_Configurations.json` (built by `python build/build.py`) in LogicMonitor
under **Modules > My Module Toolbox > Add > Import from file**. Then set `ssh.user` / `ssh.pass`
(and `f5.configsource.files` if wanted) on the BIG-IP devices and run Active Discovery.
