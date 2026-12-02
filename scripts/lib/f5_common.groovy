//!/lib-groovy/v4
// Shared preamble, prepended by build/build.py to both scripts of F5_BigIP_Configurations. The
// Collector has no include mechanism, so each embedded script carries what it uses.

F5_CONFIG_DIR = '/config'
// LogicMonitor stores at most 3 MiB per configuration.
F5_MAX_CONFIG_BYTES = 3145728

// The files that can be selected, in display order, with what each holds.
F5_FILES = [
    'bigip_base.conf'      : 'Base network and system configuration: VLANs, self IPs, device service clustering, provisioning',
    'bigip.conf'           : 'Traffic management configuration: virtual servers, pools, profiles, iRules, APM access policies, authentication',
    'bigip_script.conf'    : 'Custom iApps templates',
    'bigip_user.conf'      : 'User accounts, including password hashes',
    'user_alert.conf'      : 'Custom system alerts',
    'profile_base.conf'    : 'Default traffic management, network and system configuration',
    'low_profile_base.conf': 'Default low-level network configuration',
    'cipher.conf'          : 'Default cipher groups and rules',
    'daemon.conf'          : 'Default daemon heartbeat configuration',
    'BigDB.dat'            : 'Database keys that set system behaviour',
    'bigip.license'        : 'System licence, including the registration key',
    'startup'              : 'Custom startup script',
]
// Each partition keeps its own copy of these, under partitions/<name>/.
F5_PARTITIONED = ['bigip_base.conf', 'bigip.conf']
F5_DEFAULT_FILES = ['bigip_base.conf', 'bigip.conf']
F5_PARTITION_NAME = /[A-Za-z0-9._-]+/

// A resource property, trimmed; null when unset or blank.
def f5Prop = { String key ->
    def value = hostProps.get(key)
    (value == null || value.toString().trim().isEmpty()) ? null : value.toString().trim()
}

// f5.configsource.files read: [files: selected names in F5_FILES order, unknown: names that are
// not one of the 12]. Unset or blank selects F5_DEFAULT_FILES; 'all' in any case selects all 12.
def f5Selected = { String value ->
    def names = (value ?: '').split(',').collect { it.trim() }.findAll { it }.unique()
    if (names.isEmpty()) { return [files: F5_DEFAULT_FILES.collect(), unknown: []] }
    if (names.any { it.equalsIgnoreCase('all') }) {
        return [files: F5_FILES.keySet().toList(), unknown: names.findAll { !it.equalsIgnoreCase('all') && !F5_FILES.containsKey(it) }]
    }
    [files: F5_FILES.keySet().findAll { names.contains(it) }.toList(), unknown: names.findAll { !F5_FILES.containsKey(it) }]
}

// The wildvalue of a file: its path under /config with / as '.'. Never change this scheme: it is
// every instance's identity, and changing it orphans their history.
def f5WildvalueFor = { String relPath -> relPath.replace('/', '.') }

// The path under /config a wildvalue names, or null unless it is one of the 12 files or a
// partition's copy of a partitioned one. Nothing else ever reaches the remote shell.
def f5PathFor = { String wildvalue ->
    if (wildvalue == null) { return null }
    if (F5_FILES.containsKey(wildvalue)) { return wildvalue }
    for (name in F5_PARTITIONED) {
        def prefix = 'partitions.', suffix = '.' + name
        if (wildvalue.startsWith(prefix) && wildvalue.endsWith(suffix) && wildvalue.length() > prefix.length() + suffix.length()) {
            def partition = wildvalue.substring(prefix.length(), wildvalue.length() - suffix.length())
            // A partition named . or .. would climb out of partitions/.
            if (partition ==~ F5_PARTITION_NAME && !(partition ==~ /\.+/)) { return 'partitions/' + partition + '/' + name }
        }
    }
    null
}
