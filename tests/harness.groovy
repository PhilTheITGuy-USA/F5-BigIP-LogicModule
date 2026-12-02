// Runs the preamble's pure functions directly and the assembled scripts in dist/scripts/, and
// asserts what LogicMonitor would receive. The scripts' one transport seam is the f5TestExec
// binding variable: here it runs the scripts' real remote commands on the local shell, where
// docker-compose.yml mounts tests/fixtures/config at /config. So the remote commands, the parsing
// and the output are all the shipped code; only SSH is not (tests/live.groovy covers that).
//
// Run: docker compose -f tests/docker-compose.yml run --rm tests
// Each check prints PASS or FAILED with its name; the exit status is 1 on any failure.

def root = new File(System.getenv('F5_MODULE_ROOT') ?: '.')
def t = new F5TestSupport(root)
def note = t.&note
def lib = t.lib()

// --- file selection: f5.configsource.files -----------------------------------------------------
def DEFAULT = ['bigip_base.conf', 'bigip.conf']
def ALL12 = ['bigip_base.conf', 'bigip.conf', 'bigip_script.conf', 'bigip_user.conf', 'user_alert.conf',
             'profile_base.conf', 'low_profile_base.conf', 'cipher.conf', 'daemon.conf', 'BigDB.dat',
             'bigip.license', 'startup']
note('F5_FILES holds the 12 files in the documented order', lib.F5_FILES?.keySet()?.toList() == ALL12, "${lib.F5_FILES}")
note('F5_PARTITIONED is bigip_base.conf and bigip.conf', lib.F5_PARTITIONED == DEFAULT, "${lib.F5_PARTITIONED}")
note('F5_MAX_CONFIG_BYTES is 3 MiB', lib.F5_MAX_CONFIG_BYTES == 3145728, "${lib.F5_MAX_CONFIG_BYTES}")
def sel = { v -> lib.f5Selected?.call(v) }
note('unset selects the default pair', sel(null)?.files == DEFAULT, "${sel(null)}")
note('blank selects the default pair', sel('  ')?.files == DEFAULT, "${sel('  ')}")
def messy = sel(' bigip.conf , ,BigDB.dat,bigip.conf')
note('names are trimmed, empties and duplicates dropped, F5_FILES order kept',
    messy?.files == ['bigip.conf', 'BigDB.dat'] && messy?.unknown == [], "${messy}")
note('ALL (any case) selects all 12', sel('ALL')?.files == ALL12 && sel('all')?.files == ALL12, "${sel('ALL')}")
def wrong = sel('bigip.conf,BIGIP.CONF,nope')
note('file names match exactly; others are reported as unknown',
    wrong?.files == ['bigip.conf'] && wrong?.unknown == ['BIGIP.CONF', 'nope'], "${wrong}")
note('only unknown names select nothing', sel('nope')?.files == [] && sel('nope')?.unknown == ['nope'], "${sel('nope')}")

// --- instance identity: wildvalue <-> path under /config ---------------------------------------
def wv = { p -> lib.f5WildvalueFor?.call(p) }
def path = { w -> lib.f5PathFor?.call(w) }
note('a partition path becomes a dotted wildvalue', wv('partitions/Tenant_A/bigip.conf') == 'partitions.Tenant_A.bigip.conf', "${wv('partitions/Tenant_A/bigip.conf')}")
note('a top-level file is its own wildvalue', wv('bigip.license') == 'bigip.license', "${wv('bigip.license')}")
note('a dotted partition name decodes back to its path',
    path('partitions.Tenant.A.bigip_base.conf') == 'partitions/Tenant.A/bigip_base.conf', "${path('partitions.Tenant.A.bigip_base.conf')}")
ALL12.each { n -> note("wildvalue ${n} decodes to itself", path(n) == n, "${path(n)}") }
note('every partition wildvalue round-trips',
    ['partitions/Common_2/bigip.conf', 'partitions/a-b.c/bigip_base.conf'].every { path(wv(it)) == it })
[null, '', 'passwd', 'partitions..bigip.conf', 'partitions.x.bigip.license', 'bigip.conf;reboot',
 'partitions.a b.bigip.conf', '..bigip.conf', 'partitions.x/../y.bigip.conf', 'partitions.$(id).bigip.conf',
 "partitions.x'.bigip.conf", 'Bigip.conf', 'partitions....bigip.conf', 'partitions.....bigip_base.conf'].each { w ->
    note("wildvalue ${w == null ? 'null' : "'" + w + "'"} is refused", path(w) == null, "${path(w)}")
}

System.exit(t.finish())
